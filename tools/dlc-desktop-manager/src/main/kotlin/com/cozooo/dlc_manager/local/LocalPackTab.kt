package com.cozooo.dlc_manager.local

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.client.pack.DlcPackArchive
import com.cozooo.dlc_manager.client.pack.DlcPackInstallPlan
import com.cozooo.dlc_manager.client.pack.DlcPackInstaller
import com.cozooo.dlc_manager.client.pack.DlcPackManifest
import com.cozooo.dlc_manager.client.pack.DlcPackManifestResolver
import com.cozooo.dlc_manager.client.pack.DlcPackMeta
import com.cozooo.dlc_manager.client.pack.DlcPackMetadata
import com.cozooo.dlc_manager.client.pack.DlcPackOrder
import com.cozooo.dlc_manager.client.pack.DlcPackPackage
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateCoordinator
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.PackActionState
import com.cozooo.dlc_manager.model.PackApplyFlow
import com.cozooo.dlc_manager.model.PackDeleteFlow
import com.cozooo.dlc_manager.model.PackDeletePlan
import com.cozooo.dlc_manager.model.PackImportFlow
import com.cozooo.dlc_manager.model.PackOrderFlow
import com.cozooo.dlc_manager.model.PackPendingActionModel
import com.cozooo.dlc_manager.model.PackReplacementConfirmModel
import com.cozooo.dlc_manager.model.PackRowState
import com.cozooo.dlc_manager.model.PackToggleFlow
import com.cozooo.dlc_manager.model.PackVersionFlow
import com.cozooo.dlc_manager.model.PackVersionSelectionModel
import com.cozooo.dlc_manager.model.ServerPackListModel
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.ModalContent
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.components.decodeImageBitmap
import com.cozooo.dlc_manager.ui.shells.PackRowCard
import com.cozooo.dlc_manager.ui.shells.PackShellView
import com.cozooo.dlc_manager.ui.shells.PackVersionOption
import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.math.roundToInt

@Stable
class LocalPackTab(
    private val scope: CoroutineScope,
    private val provider: DesktopPlatformProvider,
    private val modalController: ModalController,
    private val windowProvider: () -> NucleusWindow?,
    private val copyToClipboard: (String) -> Unit,
    private val ensureRequiredResources: () -> Unit,
) {
    data class PackArchiveEntry(
        val archivePath: Path,
        val archiveOrderPath: String,
        val metadata: DlcPackMetadata,
        val displayName: String,
        val description: String,
        val author: String,
        val format: DlcPackPackage.Format,
        val icon: ImageBitmap?,
        val manifestFiles: List<DlcPackManifest.FileRef>,
    ) {
        fun key(): String = "$archiveOrderPath#${metadata.identifier}@${metadata.version}"
    }

    data class PackArchiveGroup(
        val identifier: String,
        val versions: List<PackArchiveEntry>,
        val orderKey: String,
        val selectedVersionKey: String,
    ) {
        fun displayEntry(): PackArchiveEntry? =
            versions.firstOrNull { it.key() == selectedVersionKey } ?: versions.firstOrNull()
    }

    private enum class BusyOperation { NONE, IMPORT, APPLY, DELETE }
    private enum class OperationDisplayMode { APPLYING, INSTALLING, UNINSTALLING }

    val groups = mutableStateListOf<PackArchiveGroup>()
    private val entries = mutableListOf<PackArchiveEntry>()
    private var archiveGroups: List<PackArchiveGroup> = emptyList()
    private val installedByIdentifier = HashMap<String, DlcPackMeta>()
    private val selectedVersionByIdentifier = LinkedHashMap<String, String>()
    private val pendingModel = PackPendingActionModel<PackArchiveEntry>(
        identifierResolver = { it.metadata.identifier },
        versionResolver = { it.metadata.version },
    )
    private val versionSelectionModel = PackVersionSelectionModel(
        selectedVersionByIdentifier = selectedVersionByIdentifier,
        pendingModel = pendingModel,
        identifierResolver = { it.metadata.identifier },
        versionKeyResolver = PackArchiveEntry::key,
    )
    private val pendingInstalls get() = pendingModel.pendingInstalls
    private val pendingUninstalls get() = pendingModel.pendingUninstallIds

    private val applyFlow = PackApplyFlow(LocalPackApplyActions())
    private val deleteFlow = PackDeleteFlow(LocalPackDeleteActions())
    private val toggleFlow = PackToggleFlow(LocalPackToggleActions())
    private val versionFlow = PackVersionFlow(LocalPackVersionActions())
    private val orderFlow = PackOrderFlow(LocalPackOrderActions())
    private val importFlow = PackImportFlow(LocalPackImportActions())

    private var currentArchiveOrder: List<String> = emptyList()
    private var committedArchiveOrder: List<String> = emptyList()
    private var entryArchiveOrder: List<String> = emptyList()
    private var orderSnapshotInitialized = false
    @Volatile private var cancelRequested = false
    private var cancelApplyRequested = false
    private var paused = false
    private var busyOperation = BusyOperation.NONE
    private var pausedAllowRuntimeChanges = false
    private var activeReinstallIdentifiers: Set<String> = emptySet()
    private val pausedReinstallIdentifiers = LinkedHashSet<String>()
    private var forceRefreshAfterBusy = false
    private var gameDirSelected = false
    private var loadedForCurrentGameDir = false

    var busy by mutableStateOf(false)
        private set
    var countText by mutableStateOf("")
        private set
    var statusText by mutableStateOf(I18n.tr("dlc_manager.status.select_game_dir"))
        private set
    var operationStatusText by mutableStateOf("")
        private set
    var progressVisible by mutableStateOf(false)
        private set
    var progressValue by mutableStateOf<Float?>(null)
        private set
    var actionState by mutableStateOf(PackActionState.compute(false, false, false, false))
        private set
    var revision by mutableIntStateOf(0)
        private set

    fun onGameDirChanged() {
        gameDirSelected = true
        loadedForCurrentGameDir = false
        entries.clear()
        groups.clear()
        archiveGroups = emptyList()
        countText = ""
        statusText = I18n.tr("dlc_manager.status.no_data")
        updateActionButtons()
        refreshAsync(showRefreshDone = false)
    }

    fun onTabSelected() {
        if (!gameDirSelected || loadedForCurrentGameDir) return
        refreshAsync(showRefreshDone = true)
    }

    fun refresh() = importFlow.refresh()
    fun importArchive() = importFlow.importArchive()
    fun importUrl() = importFlow.importUrl()

    fun onApplyButton() {
        when {
            busy && paused && busyOperation == BusyOperation.APPLY -> resumePausedApply()
            busy && busyOperation == BusyOperation.APPLY -> requestPauseApplyOperation()
            else -> applyFlow.start()
        }
    }

    fun onCancelButton() {
        if (busy) {
            when {
                paused && busyOperation == BusyOperation.APPLY -> requestCancelApplyOperation()
                busyOperation == BusyOperation.DELETE -> Unit
                busyOperation == BusyOperation.APPLY -> requestPauseApplyOperation()
                else -> {
                    cancelRequested = true
                    statusText = I18n.tr("dlc_manager.pack.canceling")
                    operationStatusText = I18n.tr("dlc_manager.pack.canceling")
                    updateActionButtons()
                }
            }
            return
        }
        if (hasPendingChanges()) {
            pendingModel.clear()
            currentArchiveOrder = entryArchiveOrder.toList()
            committedArchiveOrder = entryArchiveOrder.toList()
            scope.launch(Dispatchers.IO) { DlcPackOrder.save(packOrderPath(), committedArchiveOrder) }
            statusText = I18n.tr("dlc_manager.pack.changes_cancelled")
            updateActionButtons()
            refreshAsync(showRefreshDone = false)
        }
    }

    fun rowStateFor(group: PackArchiveGroup, entry: PackArchiveEntry, index: Int, total: Int): PackRowState =
        PackRowState.of(index, total, group.versions.size, entry.metadata.links, isEntryCurrentlyInstalled(entry))

    fun versionOptionsFor(group: PackArchiveGroup): List<PackVersionOption> {
        val currentKey = group.displayEntry()?.key()
        return group.versions.map { opt ->
            val label = if (isEntryCurrentlyInstalled(opt)) {
                I18n.tr("dlc_manager.pack.version_current_short", opt.metadata.version)
            } else {
                opt.metadata.version
            }
            PackVersionOption(opt.key(), label, opt.key() == currentKey)
        }
    }

    fun actionTextFor(group: PackArchiveGroup): String {
        val entry = group.displayEntry() ?: return ""
        val installed = installedByIdentifier[entry.metadata.identifier]
        val action = pendingModel.actionWithInstalledVersion(entry, installed?.version)
        return I18n.tr(action.translationKey)
    }

    fun selectVersion(group: PackArchiveGroup, option: PackVersionOption) {
        val target = group.versions.firstOrNull { it.key() == option.key } ?: return
        versionFlow.select(group, target)
    }

    fun toggleInstall(group: PackArchiveGroup) = toggleFlow.toggle(group)
    fun moveGroup(group: PackArchiveGroup, direction: Int) = orderFlow.move(group, direction)
    fun confirmDelete(group: PackArchiveGroup) = deleteFlow.confirmDelete(group)

    fun openLink(entry: PackArchiveEntry, key: String) {
        val url = entry.metadata.links[key]?.takeIf { it.isNotBlank() } ?: return
        modalController.openLink(
            title = I18n.tr("dlc_manager.pack.open_link_title"),
            message = I18n.tr("dlc_manager.pack.open_link_prompt", url),
            onCopy = {
                copyToClipboard(url)
                statusText = I18n.tr("dlc_manager.redirect.copied")
            },
            onOpen = {
                scope.launch {
                    PlatformDesktop.openUrl(url).onFailure { ex ->
                        statusText = I18n.tr("dlc_manager.status.open_failed", describeFailure(ex))
                    }
                }
            },
        )
    }

    private fun refreshAsync(showRefreshDone: Boolean = true) {
        if (!gameDirSelected) {
            statusText = I18n.tr("dlc_manager.status.select_game_dir")
            updateActionButtons()
            return
        }
        loadedForCurrentGameDir = true
        if (busy) {
            forceRefreshAfterBusy = true
            return
        }
        if (!DlcConfig.isPackFuncOn()) {
            entries.clear()
            groups.clear()
            archiveGroups = emptyList()
            countText = ""
            progressVisible = false
            statusText = I18n.tr("dlc_manager.pack.disabled")
            actionState = PackActionState.compute(available = false, busy = false, hasPendingChanges = false, busyApplyCanControl = false)
            return
        }
        progressVisible = true
        progressValue = null
        if (showRefreshDone) statusText = I18n.tr("dlc_manager.pack.scanning_local")

        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val packRoot = DlcPaths.dlcRoot().resolve("pack")
                    Files.createDirectories(packRoot)
                    val installed = loadInstalledPacks()
                    runCatching {
                        val reports = DlcPackUpdateCoordinator(DlcPaths.gameDir(), DlcPaths.dlcRoot()).uninstallIncompatibleForCurrentVersion()
                        if (reports.isNotEmpty()) {
                            scope.launch {
                                statusText = I18n.tr("dlc_manager.pack.auto_uninstalled_incompatible", reports.size)
                            }
                        }
                    }.onFailure { ex ->
                        scope.launch {
                            statusText = I18n.tr("dlc_manager.pack.auto_uninstall_failed", describeFailure(ex))
                        }
                    }
                    val refreshedInstalled = loadInstalledPacks().ifEmpty { installed }
                    val scanned = scanPackArchives(refreshedInstalled)
                    val saved = DlcPackOrder.load(packOrderPath())
                    val preserve = currentArchiveOrder.isNotEmpty() && hasOrderChanges()
                    val normalizedSaved = DlcPackOrder.normalizeOrder(saved, scanned.map { it.orderKey })
                    val targetOrder = if (preserve) {
                        DlcPackOrder.normalizeOrder(currentArchiveOrder, scanned.map { it.orderKey })
                    } else {
                        normalizedSaved
                    }
                    DlcPackOrder.save(packOrderPath(), targetOrder)
                    Triple(refreshedInstalled, scanned, Pair(normalizedSaved, targetOrder))
                }
            }
            progressVisible = false
            result.onSuccess { (installed, scanned, orders) ->
                installedByIdentifier.clear()
                installedByIdentifier.putAll(installed)
                if (!orderSnapshotInitialized) {
                    entryArchiveOrder = orders.first
                    orderSnapshotInitialized = true
                }
                val preserve = currentArchiveOrder.isNotEmpty() && hasOrderChanges()
                committedArchiveOrder = orders.second
                if (!preserve) entryArchiveOrder = committedArchiveOrder.toList()
                currentArchiveOrder = committedArchiveOrder.toList()
                rebuildWithScanned(scanned)
                countText = I18n.tr("dlc_manager.pack.count", scanned.size)
                if (showRefreshDone) {
                    statusText = I18n.tr(if (scanned.isEmpty()) "dlc_manager.pack.none_archived" else "dlc_manager.pack.refresh_done")
                }
            }.onFailure { err ->
                if (showRefreshDone) {
                    statusText = I18n.tr("dlc_manager.status.load_failed", describeFailure(err))
                }
            }
            updateActionButtons()
        }
    }

    private fun loadInstalledPacks(): Map<String, DlcPackMeta> {
        val out = HashMap<String, DlcPackMeta>()
        val packRoot = DlcPaths.dlcRoot().resolve("tmp").resolve("pack")
        if (!packRoot.isDirectory()) return out
        runCatching {
            packRoot.listDirectoryEntries().filter { it.isDirectory() }.forEach { dir ->
                DlcPackMeta.load(dir.resolve("meta.dc"))?.let { out[it.identifier] = it }
            }
        }
        return out
    }

    private fun scanPackArchives(installed: Map<String, DlcPackMeta>): List<PackArchiveGroup> {
        val found = DlcPackArchive.findArchives(DlcPaths.dlcRoot())
            .filter { it.isRegularFile() && DlcPackArchive.isArchiveFileName(it.name) }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
            .mapNotNull(::inspectArchive)
        return groupArchiveEntries(found, installed)
    }

    private fun inspectArchive(archive: Path): PackArchiveEntry? {
        var staging: Path? = null
        return try {
            staging = DlcPackArchive.extractToStaging(archive, DlcPaths.dlcRoot()).stagingDir
            val result = DlcPackPackage.inspect(staging)
            if (!result.valid || result.pack == null) return null
            val pack = result.pack
            val lang = provider.languageCode()
            val icon = pack.iconFile?.takeIf { it.isRegularFile() }?.let { runCatching { decodeImageBitmap(it.readBytes()) }.getOrNull() }
            PackArchiveEntry(
                archivePath = archive.toAbsolutePath().normalize(),
                archiveOrderPath = archiveOrderPath(archive),
                metadata = pack.metadata,
                displayName = pack.metadata.resolveDisplayName(lang),
                description = pack.metadata.resolveDescription(lang),
                author = if (pack.metadata.authors.isEmpty()) I18n.tr("dlc_manager.pack.unknown_author") else pack.metadata.authors.joinToString(", "),
                format = pack.format,
                icon = icon,
                manifestFiles = pack.manifestFiles,
            )
        } catch (_: Exception) {
            null
        } finally {
            DlcPackArchive.deleteRecursive(staging)
        }
    }

    private fun groupArchiveEntries(found: List<PackArchiveEntry>, installedMap: Map<String, DlcPackMeta>): List<PackArchiveGroup> {
        return found.groupBy { it.metadata.identifier }.map { (id, items) ->
            val versions = items.sortedWith { a, b ->
                val cmp = DlcPackMetadata.compareVersionStrings(b.metadata.version, a.metadata.version)
                if (cmp != 0) cmp else a.archiveOrderPath.compareTo(b.archiveOrderPath, ignoreCase = true)
            }
            val installed = installedMap[id]
            val orderEntry = versions.firstOrNull { installed != null && it.metadata.version == installed.version } ?: versions.first()
            val selectedKey = selectedVersionByIdentifier[id]
            val display = versions.firstOrNull { selectedKey != null && (it.key() == selectedKey || it.metadata.version == selectedKey) } ?: orderEntry
            PackArchiveGroup(id, versions, orderEntry.key(), display.key())
        }
    }

    private fun rebuildWithScanned(scanned: List<PackArchiveGroup>) {
        val sorted = scanned.sortedBy { orderIndex(it.orderKey) }
        entries.clear()
        sorted.forEach { entries.addAll(it.versions) }
        val validIds = sorted.map { it.identifier }.toSet()
        sorted.forEach { g -> g.displayEntry()?.let { selectedVersionByIdentifier[g.identifier] = it.key() } }
        selectedVersionByIdentifier.keys.retainAll(validIds)
        archiveGroups = sorted
        restorePendingInstalls()
        pendingModel.pendingUninstallIds.toList().filter { it !in installedByIdentifier }.forEach(pendingModel::remove)
        groups.clear()
        groups.addAll(archiveGroups)
        revision++
    }

    private fun restorePendingInstalls() {
        val savedKeys = pendingInstalls.mapValues { it.value.key() }
        val uninstalls = pendingUninstalls.toList()
        pendingModel.clear()
        archiveGroups.forEach { group ->
            val entry = group.displayEntry() ?: return@forEach
            val installed = installedByIdentifier[entry.metadata.identifier]
            if (!isEntryCurrentlyInstalled(entry) && entry.key() == savedKeys[entry.metadata.identifier]) {
                pendingModel.toggleWithInstalledVersion(entry, installed?.version)
            }
        }
        uninstalls.forEach { id ->
            val group = archiveGroups.firstOrNull { it.identifier == id } ?: return@forEach
            val entry = group.displayEntry() ?: return@forEach
            val installed = installedByIdentifier[id] ?: return@forEach
            if (isEntryCurrentlyInstalled(entry)) {
                pendingModel.toggleWithInstalledVersion(entry, installed.version)
            }
        }
    }

    private fun startApplyPendingChanges(allowRuntimeChanges: Boolean) {
        pausedAllowRuntimeChanges = allowRuntimeChanges
        setBusyStatus(I18n.tr("dlc_manager.pack.applying"), BusyOperation.APPLY)
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val installer = DlcPackInstaller(DlcPaths.gameDir(), DlcPaths.dlcRoot())
                    applyOrderedChanges(installer, allowRuntimeChanges)
                }
            }
            outcome.onSuccess {
                pendingModel.clear()
                pausedReinstallIdentifiers.clear()
                activeReinstallIdentifiers = emptySet()
                finishBusy(I18n.tr("dlc_manager.pack.apply_success"), refreshAfter = true)
            }.onFailure { ex ->
                if (ex is DlcDownloadService.DownloadCanceledException) {
                    if (cancelApplyRequested) finishBusy(I18n.tr("dlc_manager.pack.canceled"))
                    else pauseApplyOperation()
                } else {
                    finishBusy(I18n.tr("dlc_manager.pack.apply_failed", describeFailure(ex)))
                }
            }
        }
    }

    private fun applyOrderedChanges(installer: DlcPackInstaller, allowRuntimeChanges: Boolean) {
        val ordered = archiveGroups.sortedBy { orderIndex(it.orderKey) }
        val orderedEntries = ordered.mapNotNull(::effectiveApplyEntry)
        val reinstallIds = collectAffectedReinstallIdentifiers(orderedEntries).toMutableSet().apply {
            addAll(pausedReinstallIdentifiers)
        }
        activeReinstallIdentifiers = reinstallIds.toSet()
        val displayMode = determineOperationDisplayMode(reinstallIds)
        val hasUninstallPhase = orderedEntries.any {
            isEntryCurrentlyInstalled(it) && (it.metadata.identifier in pendingUninstalls || it.metadata.identifier in reinstallIds)
        }
        val installOffset = if (hasUninstallPhase) 0.35f else 0f
        val installSpan = if (hasUninstallPhase) 0.65f else 1f
        val uninstalled = LinkedHashSet<String>()
        for (entry in orderedEntries) {
            val id = entry.metadata.identifier
            if (id !in uninstalled && isEntryCurrentlyInstalled(entry) && (id in pendingUninstalls || id in reinstallIds)) {
                checkCanceled()
                updateProgress(operationStatusFor(displayMode, null), null, null)
                installer.uninstall(id) { msg, p ->
                    updateProgress(operationStatusFor(displayMode, msg), normalizePhaseProgress(0f, 0.35f, p), operationDetailFor(msg))
                }
                uninstalled += id
            }
        }
        val installed = LinkedHashSet<String>()
        for (entry in orderedEntries.asReversed()) {
            val id = entry.metadata.identifier
            if (id !in installed && id !in pendingUninstalls && (pendingInstalls[id] == entry || (id in reinstallIds && isEntryCurrentlyInstalled(entry)))) {
                checkCanceled()
                updateProgress(operationStatusFor(displayMode, null), installOffset, null)
                installArchive(installer, entry, allowRuntimeChanges, displayMode, installOffset, installSpan)
                installed += id
            }
        }
        checkCanceled()
        committedArchiveOrder = finalAppliedOrder()
        currentArchiveOrder = committedArchiveOrder.toList()
        entryArchiveOrder = committedArchiveOrder.toList()
        DlcPackOrder.save(packOrderPath(), committedArchiveOrder)
    }

    private fun installArchive(
        installer: DlcPackInstaller,
        entry: PackArchiveEntry,
        allowRuntimeChanges: Boolean,
        mode: OperationDisplayMode,
        offset: Float,
        span: Float,
    ) {
        var staging: Path? = null
        try {
            staging = DlcPackArchive.extractToStaging(entry.archivePath, DlcPaths.dlcRoot()).stagingDir
            val result = DlcPackPackage.inspect(staging)
            if (!result.valid || result.pack == null) throw IOException(result.error ?: "invalid DLC Pack")
            val precheck = installer.precheck(result.pack)
            if (precheck.hasBlockingIssues() || (precheck.requiresRuntimeConfirmation() && !allowRuntimeChanges)) {
                throw IOException(describePackBlockingPrecheck(precheck))
            }
            val replace = result.pack.metadata.identifier in installedByIdentifier
            val baseOptions = if (allowRuntimeChanges) {
                DlcPackInstaller.InstallOptions.applyConfirmedRuntimeChanges()
            } else {
                DlcPackInstaller.InstallOptions.strict()
            }
            val options = baseOptions
                .withProgressListener { msg, p ->
                    updateProgress(operationStatusFor(mode, msg), normalizePhaseProgress(offset, span, p), operationDetailFor(msg))
                }
                .withCancelChecker { cancelRequested }
            installer.install(result.pack, replace, options)
        } finally {
            DlcPackArchive.deleteRecursive(staging)
        }
    }

    private fun collectAffectedReinstallIdentifiers(ordered: List<PackArchiveEntry>): Set<String> {
        val finals = ordered.filter { entry ->
            entry.metadata.identifier !in pendingUninstalls &&
                (pendingInstalls[entry.metadata.identifier] == entry || isEntryCurrentlyInstalled(entry))
        }
        val affected = LinkedHashSet<String>()
        for (i in finals.indices) {
            for (j in i + 1 until finals.size) {
                val left = finals[i]
                val right = finals[j]
                if (packsHaveFileConflict(left, right) && pairOrderChanged(left, right)) {
                    affected += left.metadata.identifier
                    affected += right.metadata.identifier
                }
            }
        }
        return affected
    }

    private fun packsHaveFileConflict(left: PackArchiveEntry, right: PackArchiveEntry): Boolean {
        val lf = inspectArchiveFiles(left)
        if (lf.isEmpty()) return false
        val rf = inspectArchiveFiles(right)
        return lf.any { it in rf }
    }

    private fun pairOrderChanged(left: PackArchiveEntry, right: PackArchiveEntry): Boolean {
        val li = entryArchiveOrder.indexOf(left.key())
        val ri = entryArchiveOrder.indexOf(right.key())
        return li < 0 || ri < 0 || li > ri
    }

    private fun inspectArchiveFiles(entry: PackArchiveEntry): Set<String> {
        var staging: Path? = null
        try {
            staging = DlcPackArchive.extractToStaging(entry.archivePath, DlcPaths.dlcRoot()).stagingDir
            val result = DlcPackPackage.inspect(staging)
            if (!result.valid || result.pack == null) throw IOException(result.error ?: "invalid DLC Pack")
            var plan = DlcPackInstallPlan.build(result.pack, DlcPaths.gameDir(), DlcPaths.dlcRoot())
            plan = DlcPackInstallPlan.merge(plan, DlcPackManifestResolver.resolveManifestTargets(result.pack), DlcPaths.gameDir(), DlcPaths.dlcRoot())
            return plan.files.mapTo(LinkedHashSet()) { it.relativePath }
        } finally {
            DlcPackArchive.deleteRecursive(staging)
        }
    }

    private fun buildReplacementConfirmText(): String? =
        PackReplacementConfirmModel.message(
            PackReplacementConfirmModel.lines(
                entries = archiveGroups.mapNotNull { it.displayEntry() },
                pendingInstallPredicate = { pendingInstalls[it.metadata.identifier] == it },
                installedVersionResolver = { installedByIdentifier[it.metadata.identifier]?.version },
                targetVersionResolver = { it.metadata.version },
                displayNameResolver = { it.displayName },
            ),
            translator = { key, args -> I18n.tr(key, *args) },
        )

    private fun buildRuntimeConfirmText(): String? {
        val installer = DlcPackInstaller(DlcPaths.gameDir(), DlcPaths.dlcRoot())
        val messages = buildList {
            for (group in archiveGroups) {
                val entry = group.displayEntry() ?: continue
                if (pendingInstalls[entry.metadata.identifier] != entry) continue
                var staging: Path? = null
                try {
                    staging = DlcPackArchive.extractToStaging(entry.archivePath, DlcPaths.dlcRoot()).stagingDir
                    val result = DlcPackPackage.inspect(staging)
                    if (!result.valid || result.pack == null) {
                        add(result.error ?: "invalid DLC Pack")
                        continue
                    }
                    val precheck = installer.precheck(result.pack)
                    when {
                        precheck.hasBlockingIssues() -> add(describePackBlockingPrecheck(precheck))
                        precheck.requiresRuntimeConfirmation() ->
                            add(I18n.tr("dlc_manager.pack.runtime_confirm_entry", entry.displayName, describePackBlockingPrecheck(precheck)))
                    }
                } catch (ex: Exception) {
                    add(describeFailure(ex))
                } finally {
                    DlcPackArchive.deleteRecursive(staging)
                }
            }
        }
        return messages.joinToString("\n\n").takeIf { it.isNotEmpty() }
    }

    private fun startDeleteArchive(group: PackArchiveGroup, plan: PackDeletePlan) {
        val entry = group.displayEntry() ?: return
        if (plan.uninstallFirst) {
            setBusyStatus(plan.busyStatus(), BusyOperation.DELETE)
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        DlcPackInstaller(DlcPaths.gameDir(), DlcPaths.dlcRoot()).uninstall(entry.metadata.identifier)
                        deleteArchiveFile(group, entry)
                    }
                }
                res.onSuccess { finishBusy(plan.successMessage(), refreshAfter = true) }
                    .onFailure { ex -> finishBusy(I18n.tr("dlc_manager.pack.delete_failed", describeFailure(ex))) }
            }
            return
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { deleteArchiveFile(group, entry) } }
            res.onSuccess {
                statusText = plan.successMessage()
                refreshAsync(showRefreshDone = false)
            }.onFailure { ex ->
                statusText = I18n.tr("dlc_manager.pack.delete_failed", describeFailure(ex))
            }
        }
    }

    private fun deleteArchiveFile(group: PackArchiveGroup, entry: PackArchiveEntry) {
        Files.deleteIfExists(entry.archivePath)
        if (pendingInstalls[entry.metadata.identifier] == entry) pendingModel.remove(entry.metadata.identifier)
        if (entry.metadata.identifier in pendingUninstalls) pendingModel.remove(entry.metadata.identifier)
        val replacementKey = group.versions.firstOrNull { it.key() != entry.key() }?.key()
        currentArchiveOrder = replaceDeletedOrderKey(currentArchiveOrder, entry, replacementKey)
        committedArchiveOrder = replaceDeletedOrderKey(committedArchiveOrder, entry, replacementKey)
        entryArchiveOrder = replaceDeletedOrderKey(entryArchiveOrder, entry, replacementKey)
        DlcPackOrder.save(packOrderPath(), currentArchiveOrder)
    }

    private fun replaceDeletedOrderKey(order: List<String>, entry: PackArchiveEntry, replacementKey: String?): List<String> =
        buildList {
            for (key in order) {
                if (ServerPackListModel.identifierFromOrderKey(key) != entry.metadata.identifier) {
                    add(key)
                } else if (replacementKey != null && replacementKey !in this) {
                    add(if (key == entry.key()) replacementKey else key)
                }
            }
        }

    private fun importPackArchive() {
        if (!DlcConfig.isPackFuncOn()) {
            statusText = I18n.tr("dlc_manager.pack.disabled")
            return
        }
        scope.launch {
            val picked = PlatformDesktop.pickSingleFile(
                window = windowProvider(),
                title = I18n.tr("dlc_manager.pack.import"),
                extensions = setOf("zip", "mrpack"),
            ) ?: return@launch
            setBusyStatus(I18n.tr("dlc_manager.pack.importing"), BusyOperation.IMPORT)
            var copied: Path? = null
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    checkCanceled()
                    val target = copyArchiveToPackRoot(picked)
                    copied = target
                    checkCanceled()
                    target
                }
            }
            res.onSuccess { target ->
                finishBusy(I18n.tr("dlc_manager.pack.import_staged", target.name), refreshAfter = true)
            }.onFailure { ex ->
                withContext(Dispatchers.IO) { copied?.let { runCatching { Files.deleteIfExists(it) } } }
                finishBusy(
                    if (ex is DlcDownloadService.DownloadCanceledException) I18n.tr("dlc_manager.pack.canceled")
                    else I18n.tr("dlc_manager.pack.import_failed", describeFailure(ex)),
                )
            }
        }
    }

    private fun showImportUrlDialog(prompt: PackImportFlow.UrlImportPrompt) {
        modalController.show(
            ModalContent.UrlInput(
                title = I18n.tr("dlc_manager.pack.import_url_title"),
                urlLabel = I18n.tr("dlc_manager.pack.url_prompt"),
                urlPlaceholder = I18n.tr("dlc_manager.common.url"),
                fileNameLabel = "",
                fileNamePlaceholder = "",
                confirmLabel = I18n.tr("dlc_manager.update.url_download"),
                cancelLabel = I18n.tr("dlc_manager.common.cancel"),
                onSubmit = { url, fileName -> prompt.submit(url, fileName) },
            ),
        )
    }

    private fun startDownloadPackFromUrl(url: String) {
        setBusyStatus(I18n.tr("dlc_manager.pack.url_downloading"), BusyOperation.IMPORT)
        var dlProgress by mutableStateOf(-1f)
        var dlDetail by mutableStateOf("")
        var dlStatus by mutableStateOf(I18n.tr("dlc_manager.pack.url_downloading"))
        modalController.showReplace(
            ModalContent.Custom {
                val shape = RoundedCornerShape(8.dp)
                Column(
                    modifier = Modifier
                        .widthIn(min = 380.dp, max = 520.dp)
                        .background(DlcColors.Panel, shape)
                        .border(BorderStroke(1.dp, DlcColors.Border), shape)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(tr("dlc_manager.pack.url_download_progress_title"), style = LocalDlcTextStyles.current.modalTitle)
                    Text(dlStatus, style = LocalDlcTextStyles.current.body)
                    DlcProgressBar(progress = if (dlProgress < 0f) null else dlProgress, modifier = Modifier.fillMaxWidth())
                    if (dlDetail.isNotBlank()) Text(dlDetail, style = LocalDlcTextStyles.current.caption)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        DlcButton(
                            text = tr("dlc_manager.common.cancel_download"),
                            variant = ButtonVariant.DANGER,
                            onClick = {
                                cancelRequested = true
                                dlStatus = I18n.tr("dlc_manager.pack.canceling")
                                statusText = dlStatus
                            },
                        )
                    }
                }
            },
        )
        scope.launch {
            var downloaded: Path? = null
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val outputDir = DlcPaths.dlcRoot().resolve("pack")
                    Files.createDirectories(outputDir)
                    var fileName = DlcDownloadService.suggestFileName(url)
                        ?.takeIf { it.isNotBlank() }
                        ?: DlcDownloadUtil.sanitizeFileName(DlcDownloadUtil.extractFileNameFromUrl(url))
                    if (fileName.isNullOrBlank()) fileName = "pack.zip"
                    else if (!DlcPackArchive.isArchiveFileName(fileName)) fileName += ".zip"
                    fileName = uniqueFileName(outputDir, fileName)
                    val path = DlcDownloadService.download(
                        url,
                        outputDir,
                        fileName,
                        { done, total ->
                            val p = if (total > 0) done / total.toFloat() else -1f
                            scope.launch {
                                dlProgress = p
                                dlDetail = if (total > 0) "$done/$total" else ""
                                dlStatus = if (p >= 0f) {
                                    I18n.tr("dlc_manager.pack.url_downloading_percent", (p.coerceIn(0f, 1f) * 100f).roundToInt())
                                } else {
                                    I18n.tr("dlc_manager.pack.url_downloading")
                                }
                                progressValue = if (p < 0f) null else p
                            }
                        },
                        { cancelRequested },
                    )
                    downloaded = path
                    path
                }
            }
            modalController.dismiss()
            res.onSuccess { target ->
                finishBusy(I18n.tr("dlc_manager.pack.import_staged", target.name), refreshAfter = true)
            }.onFailure { ex ->
                withContext(Dispatchers.IO) { downloaded?.let { runCatching { Files.deleteIfExists(it) } } }
                finishBusy(
                    if (ex is DlcDownloadService.DownloadCanceledException) I18n.tr("dlc_manager.pack.canceled")
                    else I18n.tr("dlc_manager.update.url_failed", describeFailure(ex)),
                )
            }
        }
    }

    private fun copyArchiveToPackRoot(source: Path): Path {
        val packRoot = DlcPaths.dlcRoot().resolve("pack")
        Files.createDirectories(packRoot)
        var fileName = source.name.ifBlank { "pack.zip" }
        if (!DlcPackArchive.isArchiveFileName(fileName)) fileName += ".zip"
        val target = packRoot.resolve(fileName)
        if (source.toAbsolutePath().normalize() != target.toAbsolutePath().normalize()) {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
        return target
    }

    private fun uniqueFileName(dir: Path, fileName: String): String {
        if (!dir.resolve(fileName).exists()) return fileName
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        for (i in 1 until 10000) {
            val candidate = "$base-$i$ext"
            if (!dir.resolve(candidate).exists()) return candidate
        }
        return "$base-${System.nanoTime()}$ext"
    }

    private fun effectiveApplyEntry(group: PackArchiveGroup): PackArchiveEntry? {
        pendingInstalls[group.identifier]?.let { return it }
        val installed = installedByIdentifier[group.identifier]
        if (installed != null) {
            group.versions.firstOrNull { it.metadata.version == installed.version }?.let { return it }
        }
        return group.displayEntry()
    }

    private fun determineOperationDisplayMode(reinstallIds: Set<String>): OperationDisplayMode {
        val hasInstallOps = pendingInstalls.isNotEmpty() || reinstallIds.isNotEmpty()
        val hasReplacements = pendingInstalls.keys.any { it in installedByIdentifier }
        val hasUninstallOps = pendingUninstalls.isNotEmpty() || reinstallIds.isNotEmpty() || hasReplacements
        return when {
            hasUninstallOps && !hasInstallOps -> OperationDisplayMode.UNINSTALLING
            hasInstallOps && !hasUninstallOps -> OperationDisplayMode.INSTALLING
            else -> OperationDisplayMode.APPLYING
        }
    }

    private fun finalAppliedOrder(): List<String> = buildList {
        for (key in currentArchiveOrder) {
            val id = ServerPackListModel.identifierFromOrderKey(key) ?: continue
            val group = archiveGroups.firstOrNull { it.identifier == id } ?: continue
            val finalKey = resolveFinalKey(group)
            if (finalKey !in this) add(finalKey)
        }
        for (group in archiveGroups) {
            val finalKey = resolveFinalKey(group)
            if (finalKey !in this) add(finalKey)
        }
    }

    private fun resolveFinalKey(group: PackArchiveGroup): String =
        pendingInstalls[group.identifier]?.key()
            ?: if (group.identifier in pendingUninstalls) group.versions.first().key() else group.orderKey

    private fun setBusyStatus(status: String, operation: BusyOperation) {
        busy = true
        cancelRequested = false
        cancelApplyRequested = false
        paused = false
        busyOperation = operation
        statusText = status
        operationStatusText = status
        progressVisible = true
        progressValue = null
        updateActionButtons()
    }

    private fun updateProgress(status: String, progress: Float?, detail: String?) {
        scope.launch {
            operationStatusText = status
            if (!detail.isNullOrBlank()) statusText = "$status $detail"
            if (progress != null && progress >= 0f) progressValue = progress
        }
    }

    private fun finishBusy(message: String, refreshAfter: Boolean = false) {
        val requiredMayChange = busyOperation == BusyOperation.APPLY || busyOperation == BusyOperation.DELETE
        busy = false
        cancelRequested = false
        cancelApplyRequested = false
        paused = false
        busyOperation = BusyOperation.NONE
        pausedAllowRuntimeChanges = false
        statusText = message
        operationStatusText = ""
        progressVisible = false
        progressValue = null
        if (refreshAfter || forceRefreshAfterBusy) {
            forceRefreshAfterBusy = false
            refreshAsync(showRefreshDone = false)
        } else {
            updateActionButtons()
        }
        if (requiredMayChange) ensureRequiredResources()
    }

    private fun pauseApplyOperation() {
        busy = true
        cancelRequested = false
        cancelApplyRequested = false
        paused = true
        busyOperation = BusyOperation.APPLY
        statusText = I18n.tr("dlc_manager.pack.paused")
        pausedReinstallIdentifiers.clear()
        pausedReinstallIdentifiers.addAll(activeReinstallIdentifiers)
        installedByIdentifier.clear()
        installedByIdentifier.putAll(loadInstalledPacks())
        revision++
        updateActionButtons()
    }

    private fun resumePausedApply() {
        if (!paused || busyOperation != BusyOperation.APPLY) return
        val allowRuntime = pausedAllowRuntimeChanges
        busy = false
        paused = false
        cancelRequested = false
        cancelApplyRequested = false
        busyOperation = BusyOperation.NONE
        startApplyPendingChanges(allowRuntime)
    }

    private fun requestPauseApplyOperation() {
        if (busyOperation != BusyOperation.APPLY || cancelRequested) return
        cancelApplyRequested = false
        cancelRequested = true
        statusText = I18n.tr("dlc_manager.pack.pausing")
        operationStatusText = statusText
        updateActionButtons()
    }

    private fun requestCancelApplyOperation() {
        if (busyOperation != BusyOperation.APPLY) return
        cancelApplyRequested = true
        if (paused) {
            finishBusy(I18n.tr("dlc_manager.pack.canceled"))
            return
        }
        cancelRequested = true
        statusText = I18n.tr("dlc_manager.pack.canceling")
        operationStatusText = statusText
        updateActionButtons()
    }

    private fun updateActionButtons() {
        actionState = if (!busy) {
            PackActionState.compute(gameDirSelected && DlcConfig.isPackFuncOn(), false, hasPendingChanges(), false)
        } else {
            PackActionState.computeBusy(
                applying = busyOperation == BusyOperation.APPLY,
                paused = paused,
                cancelRequested = cancelRequested,
                cancelApplyRequested = cancelApplyRequested,
                deleting = busyOperation == BusyOperation.DELETE,
            )
        }
        revision++
    }

    private fun checkCanceled() {
        if (cancelRequested) throw DlcDownloadService.DownloadCanceledException("canceled")
    }

    private fun isEntryCurrentlyInstalled(entry: PackArchiveEntry): Boolean {
        val installed = installedByIdentifier[entry.metadata.identifier] ?: return false
        return entry.metadata.version == installed.version
    }

    private fun hasPendingChanges(): Boolean = pendingModel.hasOperationChanges() || hasOrderChanges()
    private fun hasOrderChanges(): Boolean = currentArchiveOrder != entryArchiveOrder
    private fun orderIndex(key: String): Int = currentArchiveOrder.indexOf(key).takeIf { it >= 0 } ?: Int.MAX_VALUE
    private fun packOrderPath(): Path = DlcPaths.migrateLegacyConfigFile("order.dc")

    private fun archiveOrderPath(archive: Path): String = runCatching {
        DlcPaths.dlcRoot().resolve("pack").toAbsolutePath().normalize()
            .relativize(archive.toAbsolutePath().normalize()).toString().replace('\\', '/')
    }.getOrDefault(archive.name)

    private fun normalizePhaseProgress(offset: Float, span: Float, progress: Float): Float =
        if (progress < 0f) -1f else offset + progress.coerceIn(0f, 1f) * span

    private fun operationStatusFor(mode: OperationDisplayMode, fallback: String?): String =
        if (fallback == "dlc_manager.pack.selecting_source") I18n.tr("dlc_manager.pack.selecting_source")
        else when (mode) {
            OperationDisplayMode.UNINSTALLING -> I18n.tr("dlc_manager.pack.operation_uninstalling")
            OperationDisplayMode.INSTALLING -> I18n.tr("dlc_manager.pack.operation_installing")
            OperationDisplayMode.APPLYING -> I18n.tr("dlc_manager.pack.operation_applying")
        }

    private fun operationDetailFor(raw: String?): String? {
        val value = raw.orEmpty().trim()
        return when {
            value.isEmpty() || value == "dlc_manager.pack.selecting_source" -> null
            value.startsWith("Downloading ") -> I18n.tr("dlc_manager.pack.downloading_file", value.removePrefix("Downloading "))
            value.startsWith("Resolved ") -> I18n.tr("dlc_manager.pack.resolved_file", value.removePrefix("Resolved "))
            value.startsWith("Installing ") -> I18n.tr("dlc_manager.pack.installing", value.removePrefix("Installing "))
            value.startsWith("Uninstalling installed DLC items") -> I18n.tr("dlc_manager.pack.operation_uninstalling")
            value.startsWith("Uninstalling ") -> I18n.tr("dlc_manager.pack.uninstalling", value.removePrefix("Uninstalling "))
            value.startsWith("Restoring ") -> I18n.tr("dlc_manager.pack.restoring_file", value.removePrefix("Restoring "))
            value.startsWith("Preparing ") -> I18n.tr("dlc_manager.pack.preparing_pack", value.removePrefix("Preparing "))
            value.startsWith("Backing up ") -> I18n.tr("dlc_manager.pack.backing_up_pack", value.removePrefix("Backing up "))
            value == "Applying runtime changes" -> I18n.tr("dlc_manager.pack.applying_runtime")
            value == "Writing metadata" -> I18n.tr("dlc_manager.pack.writing_metadata")
            value.startsWith("Installed ") -> I18n.tr("dlc_manager.pack.installed_pack", value.removePrefix("Installed "))
            value.startsWith("Uninstalled ") -> I18n.tr("dlc_manager.pack.uninstalled_pack", value.removePrefix("Uninstalled "))
            value.startsWith("dlc_manager.") -> I18n.tr(value)
            else -> value
        }
    }

    private fun describePackBlockingPrecheck(precheck: DlcPackInstaller.PrecheckResult): String {
        val messages = buildList {
            if (precheck.incompatibleVersions.isNotEmpty()) add(I18n.tr("dlc_manager.pack.incompatible_versions", precheck.incompatibleVersions.take(6).joinToString(", ")))
            if (precheck.missingDependencies.isNotEmpty()) add(I18n.tr("dlc_manager.pack.missing_dependencies", precheck.missingDependencies.take(6).joinToString(", ")))
            if (precheck.dlcToEnable.isNotEmpty()) add(I18n.tr("dlc_manager.pack.enable_dlc", precheck.dlcToEnable.take(6).joinToString(", ")))
            if (precheck.presetsToEnable.isNotEmpty()) add(I18n.tr("dlc_manager.pack.enable_presets", precheck.presetsToEnable.take(6).joinToString(", ")))
            if (precheck.dlcToDisable.isNotEmpty()) add(I18n.tr("dlc_manager.pack.disable_dlc", precheck.dlcToDisable.take(6).joinToString(", ")))
            if (precheck.presetsToDisable.isNotEmpty()) add(I18n.tr("dlc_manager.pack.disable_presets", precheck.presetsToDisable.take(6).joinToString(", ")))
        }
        return messages.joinToString("\n").ifBlank { "unknown" }
    }

    private fun describeFailure(ex: Throwable?): String =
        ex?.message?.takeIf { it.isNotBlank() } ?: ex?.javaClass?.simpleName ?: "error"

    private inner class LocalPackApplyActions : PackApplyFlow.Actions {
        override fun enabled() = DlcConfig.isPackFuncOn()
        override fun busy() = busy
        override fun hasPendingChanges() = this@LocalPackTab.hasPendingChanges()
        override fun hasOperationChanges() = pendingModel.hasOperationChanges()
        override fun replacementConfirmText() =
            if (enabled() && !busy && hasPendingChanges() && hasOperationChanges()) buildReplacementConfirmText() else null
        override fun runtimeConfirmText() =
            if (enabled() && !busy && hasPendingChanges() && hasOperationChanges()) buildRuntimeConfirmText() else null
        override fun disabled() { statusText = I18n.tr("dlc_manager.pack.disabled") }
        override fun commitOrderOnly() {
            committedArchiveOrder = currentArchiveOrder.toList()
            entryArchiveOrder = committedArchiveOrder.toList()
            scope.launch(Dispatchers.IO) { DlcPackOrder.save(packOrderPath(), committedArchiveOrder) }
            statusText = I18n.tr("dlc_manager.pack.order_applied")
            updateActionButtons()
        }
        override fun confirmReplacement(message: String, confirm: () -> Unit) =
            modalController.confirm(I18n.tr("dlc_manager.pack.apply_confirm_title"), message, I18n.tr("dlc_manager.common.confirm"), I18n.tr("dlc_manager.common.cancel"), onConfirm = confirm)
        override fun confirmRuntime(message: String, allowRuntimeChanges: Boolean, confirm: () -> Unit) =
            modalController.confirm(I18n.tr("dlc_manager.pack.runtime_confirm_title"), message, I18n.tr("dlc_manager.common.confirm"), I18n.tr("dlc_manager.common.cancel"), onConfirm = confirm)
        override fun startApply(allowRuntimeChanges: Boolean) = startApplyPendingChanges(allowRuntimeChanges)
    }

    private inner class LocalPackDeleteActions : PackDeleteFlow.Actions<PackArchiveGroup> {
        override fun enabled() = DlcConfig.isPackFuncOn()
        override fun displayName(item: PackArchiveGroup) = item.displayEntry()?.displayName.orEmpty()
        override fun installed(item: PackArchiveGroup) = item.displayEntry()?.let(::isEntryCurrentlyInstalled) == true
        override fun disabled() { statusText = I18n.tr("dlc_manager.pack.disabled") }
        override fun confirm(plan: PackDeletePlan, onConfirm: () -> Unit) =
            modalController.confirm(plan.title(), plan.confirmMessage(), I18n.tr("dlc_manager.common.confirm"), I18n.tr("dlc_manager.common.cancel"), onConfirm = onConfirm)
        override fun delete(item: PackArchiveGroup, plan: PackDeletePlan) = startDeleteArchive(item, plan)
    }

    private inner class LocalPackToggleActions : PackToggleFlow.Actions<PackArchiveGroup, PackArchiveEntry> {
        override fun enabled() = DlcConfig.isPackFuncOn()
        override fun displayEntry(group: PackArchiveGroup) = group.displayEntry()
        override fun disabled() { statusText = I18n.tr("dlc_manager.pack.disabled") }
        override fun toggle(group: PackArchiveGroup, entry: PackArchiveEntry) {
            pendingModel.toggleWithInstalledVersion(entry, installedByIdentifier[entry.metadata.identifier]?.version)
        }
        override fun refresh() = updateActionButtons()
    }

    private inner class LocalPackVersionActions : PackVersionFlow.Actions<PackArchiveGroup, PackArchiveEntry> {
        override fun groupIdentifier(group: PackArchiveGroup) = group.identifier
        override fun entryKey(entry: PackArchiveEntry) = entry.key()
        override fun select(entry: PackArchiveEntry) = versionSelectionModel.select(entry)
        override fun updateGroup(identifier: String, selectedVersionKey: String) {
            archiveGroups = archiveGroups.map { if (it.identifier == identifier) it.copy(selectedVersionKey = selectedVersionKey) else it }
            groups.clear()
            groups.addAll(archiveGroups)
        }
        override fun refresh() = updateActionButtons()
    }

    private inner class LocalPackOrderActions : PackOrderFlow.Actions<PackArchiveGroup> {
        override fun items() = archiveGroups
        override fun collectOrder(reordered: List<PackArchiveGroup>) = reordered.map { it.orderKey }
        override fun apply(reordered: List<PackArchiveGroup>, moved: PackArchiveGroup, order: List<String>) {
            currentArchiveOrder = order
            scope.launch(Dispatchers.IO) { DlcPackOrder.save(packOrderPath(), currentArchiveOrder) }
            archiveGroups = reordered
            groups.clear()
            groups.addAll(reordered)
            updateActionButtons()
        }
    }

    private inner class LocalPackImportActions : PackImportFlow.Actions {
        override fun enabled() = gameDirSelected
        override fun disabled() { statusText = I18n.tr("dlc_manager.status.select_game_dir") }
        override fun refresh() = refreshAsync(showRefreshDone = true)
        override fun importArchive() = importPackArchive()
        override fun promptUrlImport(prompt: PackImportFlow.UrlImportPrompt) = showImportUrlDialog(prompt)
        override fun emptyUrl() { statusText = I18n.tr("dlc_manager.update.url_empty") }
        override fun importUrl(url: String, fileName: String) = startDownloadPackFromUrl(url)
    }
}

@Composable
fun LocalPackTabView(tab: LocalPackTab) {
    tab.revision
    PackShellView(
        groups = tab.groups,
        keyOf = { it.identifier },
        actionState = tab.actionState,
        countText = tab.countText,
        operationStatus = tab.operationStatusText,
        statusText = tab.statusText,
        progressVisible = tab.progressVisible,
        progressValue = tab.progressValue,
        onRefresh = tab::refresh,
        onImport = tab::importArchive,
        onImportUrl = tab::importUrl,
        onApply = tab::onApplyButton,
        onCancel = tab::onCancelButton,
        rowContent = { index, total, group ->
            val entry = group.displayEntry() ?: return@PackShellView
            val options = tab.versionOptionsFor(group)
            PackRowCard(
                state = tab.rowStateFor(group, entry, index, total),
                title = entry.displayName,
                author = tr("dlc_manager.pack.author_prefix", entry.author),
                description = entry.description.ifBlank { entry.metadata.identifier },
                icon = entry.icon,
                iconFallback = entry.displayName,
                versionOptions = options,
                selectedVersion = options.firstOrNull { it.selected },
                actionText = tab.actionTextFor(group),
                onSelectVersion = { tab.selectVersion(group, it) },
                onOpenHomepage = { tab.openLink(entry, "homepage") },
                onMoveUp = { tab.moveGroup(group, -1) },
                onMoveDown = { tab.moveGroup(group, 1) },
                onToggleInstall = { tab.toggleInstall(group) },
                onDelete = { tab.confirmDelete(group) },
                onOpenIssue = { tab.openLink(entry, "issue") },
                onOpenSponsor = { tab.openLink(entry, "sponsor") },
            )
        },
    )
}
