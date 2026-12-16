package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.DlcClientRuntime
import com.cozooo.dlc_manager.client.core.DlcFilePicker
import com.cozooo.dlc_manager.client.core.DlcMarkdownRenderer
import com.cozooo.dlc_manager.client.core.DlcTextFormatter
import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.pack.DlcPackArchive
import com.cozooo.dlc_manager.client.pack.DlcPackPreviewLoader
import com.cozooo.dlc_manager.client.pack.DlcPackManifestResolver
import com.cozooo.dlc_manager.client.pack.DlcPackInstaller
import com.cozooo.dlc_manager.client.pack.DlcPackInstallPlan
import com.cozooo.dlc_manager.client.pack.DlcPackMeta
import com.cozooo.dlc_manager.client.pack.DlcPackMetadata
import com.cozooo.dlc_manager.client.pack.DlcPackOrder
import com.cozooo.dlc_manager.client.pack.DlcPackPackage
import com.cozooo.dlc_manager.client.remote.DlcRemoteMarker
import com.cozooo.dlc_manager.client.remote.DlcRemoteManager
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.mojang.blaze3d.platform.NativeImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.deleteIfExists

class DlcPackManagerScreen(
    private val parent: Screen?,
) : DlcPackPageScreen(DlcUiPage.LOCAL_PACKS, parent, DlcTextCompat.translatable("dlc_manager.pack.manager_title")) {
    private val pendingInstalls = LinkedHashMap<String, PackArchiveEntry>()
    private val pendingUninstalls = LinkedHashSet<String>()
    private var archiveGroups: List<PackArchiveGroup> = emptyList()
    private var entryArchiveOrder: List<String> = emptyList()
    private var committedArchiveOrder: List<String> = emptyList()
    private var currentArchiveOrder: List<String> = emptyList()
    private var orderSnapshotInitialized = false
    private var installedByIdentifier: Map<String, DlcPackMeta> = emptyMap()
    private val selectedVersionByIdentifier = LinkedHashMap<String, String>()
    private sealed interface Operation {
        data object Idle : Operation
        data object Import : Operation
        data object Delete : Operation
        data object Checking : Operation
        class Apply(val allowRuntimeChanges: Boolean) : Operation
        class Paused(val apply: Apply, val reinstall: Set<String>) : Operation
    }

    private enum class Stop { PAUSE, CANCEL }

    private data class Progress(
        val message: Component? = null,
        val fraction: Float = -1f,
        val detail: Component? = null,
        val stop: Stop? = null,
    )

    private var status: Component? = null
    private var operation: Operation = Operation.Idle
    private val progress = MutableStateFlow(Progress())
    private val busy get() = operation != Operation.Idle
    private val cancelRequested get() = progress.value.stop != null
    private var iconTextureSerial = 0
    private val previewLoader = DlcPackPreviewLoader()
    private var scanning = false

    private fun openCompletePacks() {
        val missing = DlcRemoteManager.collectMissingDlcPacks()
        if (missing.isEmpty()) {
            status = DlcTextCompat.translatable("dlc_manager.pack.complete_none")
            refreshPage()
            return
        }
        Minecraft.getInstance().setScreen(
            DlcRemoteDownloadScreen(
                this,
                missing,
                DlcRemoteMarker.PART_DLC_PACK,
                DlcTextCompat.translatable("dlc_manager.pack.complete_title"),
            )
        )
    }

    private fun installButtonLabel(group: PackArchiveGroup): Component {
        val entry = group.displayEntry
        val installed = installedByIdentifier[entry.metadata.identifier]
        val compare = installed?.let { DlcPackMetadata.compareVersionStrings(entry.metadata.version, it.version) } ?: 0
        if (pendingInstalls[entry.metadata.identifier] === entry) {
            return when {
                installed == null -> DlcTextCompat.translatable("dlc_manager.pack.pending_install")
                compare > 0 -> DlcTextCompat.translatable("dlc_manager.pack.pending_upgrade")
                compare < 0 -> DlcTextCompat.translatable("dlc_manager.pack.pending_downgrade")
                else -> DlcTextCompat.translatable("dlc_manager.pack.pending_install")
            }
        }
        if (pendingUninstalls.contains(entry.metadata.identifier)) return DlcTextCompat.translatable("dlc_manager.pack.pending_uninstall")
        if (installed != null && compare == 0) return DlcTextCompat.translatable("dlc_manager.pack.uninstall")
        if (installed != null) {
            return if (compare > 0) DlcTextCompat.translatable("dlc_manager.pack.upgrade") else DlcTextCompat.translatable("dlc_manager.pack.downgrade")
        }
        return DlcTextCompat.translatable("dlc_manager.pack.install")
    }

    private fun toggleInstall(group: PackArchiveGroup) {
        val entry = group.displayEntry
        val identifier = entry.metadata.identifier
        if (pendingUninstalls.remove(identifier)) {
            pendingInstalls.remove(identifier)
        } else if (isEntryCurrentlyInstalled(entry)) {
            pendingUninstalls.add(identifier)
            pendingInstalls.remove(identifier)
        } else if (pendingInstalls[identifier] === entry) {
            pendingInstalls.remove(identifier)
        } else {
            pendingInstalls[identifier] = entry
        }
        refreshPage()
    }

    private fun confirmDeleteArchive(group: PackArchiveGroup) {
        val entry = group.displayEntry
        val uninstallFirst = isEntryCurrentlyInstalled(entry)
        Minecraft.getInstance().setScreen(
            DlcConfirmScreen(
                { accepted ->
                    Minecraft.getInstance().setScreen(this)
                    if (accepted) {
                        startDeleteArchive(group, uninstallFirst)
                    }
                },
                DlcTextCompat.translatable("dlc_manager.pack.delete_confirm_title"),
                DlcTextCompat.translatable(
                    if (uninstallFirst) "dlc_manager.pack.delete_confirm_uninstall" else "dlc_manager.pack.delete_confirm",
                    entry.displayName,
                ),
                DlcConfirmUtil.confirmYes(),
                DlcConfirmUtil.confirmNo(),
            )
        )
    }

    private fun startDeleteArchive(group: PackArchiveGroup, uninstallFirst: Boolean) {
        if (busy) return
        val entry = group.displayEntry
        val message = DlcTextCompat.translatable("dlc_manager.pack.operation_uninstalling")
        begin(Operation.Delete, message)
        DlcClientRuntime.clientTasks.launch {
            updateIO {
                if (uninstallFirst) {
                    val installer = DlcPackInstaller(DlcPaths.gameDir(), DlcPaths.dlcRoot())
                    installer.uninstall(entry.metadata.identifier) { _, fraction -> updateOperationProgress(message, fraction) }
                }
                entry.archivePath.deleteIfExists()
            }.fold({
                removeDeletedArchive(group)
                val key = if (uninstallFirst) "dlc_manager.pack.delete_uninstalled_success" else "dlc_manager.pack.delete_success"
                finishBusy(DlcTextCompat.translatable(key, entry.displayName), uninstallFirst)
            }, { finishBusy(DlcTextCompat.translatable("dlc_manager.pack.delete_failed", describeFailure(it))) })
        }
    }

    private fun removeDeletedArchive(group: PackArchiveGroup) {
        val entry = group.displayEntry
        if (pendingInstalls[entry.metadata.identifier] === entry) pendingInstalls.remove(entry.metadata.identifier)
        pendingUninstalls.remove(entry.metadata.identifier)
        val replacementKey = group.versions.firstOrNull { it.key != entry.key }?.key
        currentArchiveOrder = replaceOrRemoveDeletedOrderKey(currentArchiveOrder, entry, replacementKey)
        committedArchiveOrder = replaceOrRemoveDeletedOrderKey(committedArchiveOrder, entry, replacementKey)
        entryArchiveOrder = replaceOrRemoveDeletedOrderKey(entryArchiveOrder, entry, replacementKey)
        saveLiveOrder(currentArchiveOrder)
    }

    private fun replaceOrRemoveDeletedOrderKey(order: List<String>, entry: PackArchiveEntry, replacementKey: String?): List<String> {
        val out = ArrayList<String>(order.size)
        for (key in order) {
            if (!orderKeyMatchesIdentifier(key, entry.metadata.identifier)) {
                out.add(key)
                continue
            }
            if (replacementKey != null && !out.contains(replacementKey)) {
                out.add(if (key == entry.key) replacementKey else key)
            }
        }
        return out
    }

    private fun confirmOpenLink(entry: PackArchiveEntry, key: String) {
        val url = entry.metadata.links[key]
        if (url.isNullOrBlank()) {
            return
        }
        Minecraft.getInstance().setScreen(
            DlcConfirmScreen(
                { accepted ->
                    Minecraft.getInstance().setScreen(this)
                    if (accepted) {
                        DlcScreenCompat.openUri(url)
                    }
                },
                DlcTextCompat.translatable("dlc_manager.pack.open_link_title"),
                DlcTextCompat.translatable("dlc_manager.pack.open_link_prompt", url),
                DlcConfirmUtil.confirmYes(),
                DlcConfirmUtil.confirmNo(),
            )
        )
    }

    private fun versionOptionLabel(entry: PackArchiveEntry): Component {
        val version = DlcTextCompat.literal(entry.metadata.version)
        return if (isEntryCurrentlyInstalled(entry)) {
            DlcTextCompat.translatable("dlc_manager.pack.version_current_short", version)
        } else {
            version
        }
    }

    private fun moveEntry(index: Int, direction: Int) {
        val target = index + direction
        if (target !in archiveGroups.indices) return
        val mutable = ArrayList(archiveGroups)
        val entry = mutable.removeAt(index)
        mutable.add(target, entry)
        archiveGroups = mutable
        currentArchiveOrder = collectArchiveKeys(archiveGroups)
        saveLiveOrder(currentArchiveOrder)

        refreshPage()
    }

    private fun importPackArchive() {
        if (!DlcConfig.isPackFuncOn()) {
            status = DlcTextCompat.translatable("dlc_manager.pack.disabled")
            return
        }
        val zip = DlcFilePicker.pickPackArchive(DlcTextCompat.translatable("dlc_manager.pack.import").string) ?: return
        begin(Operation.Import, DlcTextCompat.translatable("dlc_manager.pack.importing"))
        DlcClientRuntime.clientTasks.launch {
            val result = updateIO {
                DlcPackArchive.importArchive(zip, DlcPaths.dlcRoot().resolve("pack")) { cancelRequested }
            }
            finishBusy(result.fold({ copied ->
                if (copied == null) DlcTextCompat.translatable("dlc_manager.pack.canceled")
                else DlcTextCompat.translatable("dlc_manager.pack.import_staged", copied.fileName.toString())
            }, { DlcTextCompat.translatable("dlc_manager.pack.import_failed", describeFailure(it)) }))
        }
    }

    fun importDownloadedPack(zip: Path?) {
        if (zip != null) {
            status = DlcTextCompat.translatable("dlc_manager.pack.import_staged", zip.fileName.toString())
            refreshEntries()
            refreshPage()
        }
    }

    private fun applyPendingChanges() {
        if (!hasPendingChanges() || busy) return
        if (!hasPackOperationChanges()) {
            commitCurrentOrderWithoutRestart()
            return
        }
        val confirmText = buildReplacementConfirmText()
        if (confirmText != null) {
            Minecraft.getInstance().setScreen(
                DlcConfirmScreen(
                    { accepted ->
                        Minecraft.getInstance().setScreen(this)
                        if (accepted) {
                            continueApplyAfterReplacementConfirm()
                        }
                    },
                    DlcTextCompat.translatable("dlc_manager.pack.apply_confirm_title"),
                    DlcTextCompat.literal(confirmText),
                    DlcConfirmUtil.confirmYes(),
                    DlcConfirmUtil.confirmNo(),
                )
            )
            return
        }
        continueApplyAfterReplacementConfirm()
    }

    private fun continueApplyAfterReplacementConfirm() {
        if (pendingInstalls.isEmpty()) return startApplyPendingChanges(false)
        begin(Operation.Checking, DlcTextCompat.translatable("dlc_manager.pack.applying"))
        DlcClientRuntime.clientTasks.launch {
            val message = updateIO(::buildRuntimeConfirmText).getOrElse {
                finishBusy(DlcTextCompat.translatable("dlc_manager.pack.apply_failed", describeFailure(it)))
                return@launch
            }
            operation = Operation.Idle
            status = null
            if (Minecraft.getInstance().screen === this@DlcPackManagerScreen) confirmRuntimeChanges(message)
        }
    }

    private fun confirmRuntimeChanges(runtimeConfirmText: String?) {
        if (runtimeConfirmText != null) {
            Minecraft.getInstance().setScreen(
                DlcConfirmScreen(
                    { accepted ->
                        Minecraft.getInstance().setScreen(this)
                        if (accepted) {
                            startApplyPendingChanges(true)
                        }
                    },
                    DlcTextCompat.translatable("dlc_manager.pack.runtime_confirm_title"),
                    DlcTextCompat.literal(runtimeConfirmText),
                    DlcConfirmUtil.confirmYes(),
                    DlcConfirmUtil.confirmNo(),
                )
            )
            return
        }
        startApplyPendingChanges(false)
    }

    private fun commitCurrentOrderWithoutRestart() {
        committedArchiveOrder = currentArchiveOrder.toList()
        entryArchiveOrder = committedArchiveOrder.toList()
        DlcPackOrder.save(packOrderPath(), committedArchiveOrder)
        status = DlcTextCompat.translatable("dlc_manager.pack.order_applied")
        refreshPage()
    }

    private fun startApplyPendingChanges(allowRuntimeChanges: Boolean, resume: Set<String> = emptySet()) {
        val apply = Operation.Apply(allowRuntimeChanges)
        begin(apply, DlcTextCompat.translatable("dlc_manager.pack.applying"), 0f)
        DlcClientRuntime.clientTasks.launch {
            val reinstall = resume.toMutableSet()
            updateIO { applyOrderedChanges(allowRuntimeChanges, reinstall) }.fold({ order ->
                committedArchiveOrder = order
                currentArchiveOrder = order
                entryArchiveOrder = order
                pendingUninstalls.clear()
                pendingInstalls.clear()
                finishBusy(DlcTextCompat.translatable("dlc_manager.pack.apply_success"), true)
            }, { error ->
                when {
                    error !is DlcDownloadService.DownloadCanceledException ->
                        finishBusy(DlcTextCompat.translatable("dlc_manager.pack.apply_failed", describeFailure(error)))
                    progress.value.stop == Stop.CANCEL -> finishBusy(DlcTextCompat.translatable("dlc_manager.pack.canceled"))
                    else -> {
                        for (group in archiveGroups) {
                            if (group.identifier !in reinstall) continue
                            val entry = effectiveApplyEntry(group)
                            pendingInstalls[group.identifier] = entry
                            selectedVersionByIdentifier[group.identifier] = entry.key
                        }
                        refreshEntries()
                        begin(Operation.Paused(apply, reinstall), DlcTextCompat.translatable("dlc_manager.pack.paused"))
                    }
                }
            })
        }
    }

    private fun applyOrderedChanges(allowRuntimeChanges: Boolean, reinstallIdentifiers: MutableSet<String>): List<String> {
        val installer = DlcPackInstaller(DlcPaths.gameDir(), DlcPaths.dlcRoot())
        val ordered = archiveGroups.map(::effectiveApplyEntry)
        val retained = ordered.filter { entry ->
            val id = entry.metadata.identifier
            id !in pendingUninstalls && (pendingInstalls[id] === entry || isEntryCurrentlyInstalled(entry))
        }
        DlcPackOrder.reorderedConflicts(retained, entryArchiveOrder, PackArchiveEntry::key) {
            checkCanceled()
            inspectArchiveFiles(it)
        }.mapTo(reinstallIdentifiers) { it.metadata.identifier }
        val displayMode = determineOperationDisplayMode(reinstallIdentifiers)
        val hasUninstallPhase = ordered.any { entry ->
            val identifier = entry.metadata.identifier
            isEntryCurrentlyInstalled(entry) && (pendingUninstalls.contains(identifier) || reinstallIdentifiers.contains(identifier))
        }
        val installOffset = if (hasUninstallPhase) 0.35f else 0f
        val installSpan = if (hasUninstallPhase) 0.65f else 1f
        for (entry in ordered) {
            val id = entry.metadata.identifier
            if (!isEntryCurrentlyInstalled(entry) || (id !in pendingUninstalls && id !in reinstallIdentifiers)) continue
            checkCanceled()
            updateOperationProgress(operationStatusFor(displayMode), -1f)
            installer.uninstall(id) { message, fraction ->
                updateOperationProgress(operationStatusFor(displayMode, message), normalizePhaseProgress(0f, 0.35f, fraction), operationDetailFor(message))
            }
        }
        for (entry in ordered.asReversed()) {
            val id = entry.metadata.identifier
            if (id in pendingUninstalls) continue
            if (pendingInstalls[id] !== entry && !(id in reinstallIdentifiers && isEntryCurrentlyInstalled(entry))) continue
            checkCanceled()
            updateOperationProgress(operationStatusFor(displayMode), installOffset)
            installArchive(installer, entry, allowRuntimeChanges, displayMode, installOffset, installSpan)
        }
        checkCanceled()
        return finalAppliedOrder().also(::saveLiveOrder)
    }

    private fun effectiveApplyEntry(group: PackArchiveGroup): PackArchiveEntry {
        pendingInstalls[group.identifier]?.let { return it }
        val installedVersion = installedByIdentifier[group.identifier]?.version
        if (installedVersion != null) {
            group.versions.firstOrNull { it.metadata.version == installedVersion }?.let { return it }
        }
        return group.displayEntry
    }

    private fun finalAppliedOrder() = archiveGroups.map { group ->
        pendingInstalls[group.identifier]?.key
            ?: if (group.identifier in pendingUninstalls) group.versions.first().key else group.orderKey
    }

    private fun determineOperationDisplayMode(reinstallIdentifiers: Set<String>): OperationDisplayMode {
        val hasInstallOps = pendingInstalls.isNotEmpty() || reinstallIdentifiers.isNotEmpty()
        val hasReplacementInstalls = pendingInstalls.keys.any { installedByIdentifier.containsKey(it) }
        val hasUninstallOps = pendingUninstalls.isNotEmpty() || reinstallIdentifiers.isNotEmpty() || hasReplacementInstalls
        return when {
            hasUninstallOps && !hasInstallOps -> OperationDisplayMode.UNINSTALLING
            hasInstallOps && !hasUninstallOps -> OperationDisplayMode.INSTALLING
            else -> OperationDisplayMode.APPLYING
        }
    }

    private fun isEntryCurrentlyInstalled(entry: PackArchiveEntry): Boolean =
        installedByIdentifier[entry.metadata.identifier]?.version == entry.metadata.version

    private fun inspectArchiveFiles(entry: PackArchiveEntry): Set<String> {
        var staging: Path? = null
        return try {
            staging = DlcPackArchive.extractToStaging(entry.archivePath, DlcPaths.dlcRoot()).stagingDir
            val result = DlcPackPackage.inspect(staging)
            val pack = result.pack
            if (!result.valid || pack == null) {
                throw IOException(result.error ?: "invalid DLC Pack")
            }
            val plan = DlcPackInstallPlan.build(pack, DlcPaths.gameDir(), DlcPaths.dlcRoot())
            DlcPackInstallPlan.merge(plan, DlcPackManifestResolver.resolveManifestTargets(pack), DlcPaths.gameDir(), DlcPaths.dlcRoot())
                .files
                .mapTo(LinkedHashSet()) { it.relativePath }
        } finally {
            DlcPackArchive.deleteRecursive(staging)
        }
    }

    private fun buildReplacementConfirmText(): String? {
        val lines = ArrayList<String>()
        for (group in archiveGroups) {
            val entry = group.displayEntry
            if (pendingInstalls[entry.metadata.identifier] !== entry) {
                continue
            }
            val installed = installedByIdentifier[entry.metadata.identifier] ?: continue
            val compare = DlcPackMetadata.compareVersionStrings(entry.metadata.version, installed.version)
            if (compare > 0) {
                lines.add(DlcTextCompat.translatable("dlc_manager.pack.apply_confirm_upgrade", entry.displayNameText, installed.version, entry.metadata.version).string)
            } else if (compare < 0) {
                lines.add(DlcTextCompat.translatable("dlc_manager.pack.apply_confirm_downgrade", entry.displayNameText, installed.version, entry.metadata.version).string)
            } else {
                lines.add(DlcTextCompat.translatable("dlc_manager.pack.apply_confirm_replace", entry.displayNameText, installed.version).string)
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private fun buildRuntimeConfirmText(): String? {
        val messages = ArrayList<String>()
        val installer = DlcPackInstaller(DlcPaths.gameDir(), DlcPaths.dlcRoot())
        for (group in archiveGroups) {
            val entry = group.displayEntry
            if (pendingInstalls[entry.metadata.identifier] !== entry) {
                continue
            }
            var staging: Path? = null
            try {
                staging = DlcPackArchive.extractToStaging(entry.archivePath, DlcPaths.dlcRoot()).stagingDir
                val result = DlcPackPackage.inspect(staging)
                val pack = result.pack
                if (!result.valid || pack == null) {
                    messages.add(result.error ?: "invalid DLC Pack")
                    continue
                }
                val precheck = installer.precheck(pack)
                if (precheck.hasBlockingIssues()) {
                    messages.add(DlcConfirmUtil.describePackBlockingPrecheck(precheck))
                    continue
                }
                if (precheck.requiresRuntimeConfirmation()) {
                    messages.add(
                        DlcTextCompat.translatable(
                            "dlc_manager.pack.runtime_confirm_entry",
                            entry.displayNameText,
                            DlcConfirmUtil.describePackBlockingPrecheck(precheck),
                        ).string
                    )
                }
            } catch (ex: Exception) {
                messages.add(describeFailure(ex))
            } finally {
                DlcPackArchive.deleteRecursive(staging)
            }
        }
        return messages.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    @Throws(IOException::class)
    private fun installArchive(
        installer: DlcPackInstaller,
        entry: PackArchiveEntry,
        allowRuntimeChanges: Boolean,
        displayMode: OperationDisplayMode,
        installOffset: Float,
        installSpan: Float,
    ) {
        var staging: Path? = null
        try {
            staging = DlcPackArchive.extractToStaging(entry.archivePath, DlcPaths.dlcRoot()).stagingDir
            val result = DlcPackPackage.inspect(staging)
            val pack = result.pack
            if (!result.valid || pack == null) throw IOException(result.error ?: "invalid DLC Pack")
            val precheck = installer.precheck(pack)
            if (precheck.hasBlockingIssues() || (precheck.requiresRuntimeConfirmation() && !allowRuntimeChanges)) {
                throw IOException(DlcConfirmUtil.describePackBlockingPrecheck(precheck))
            }
            val replace = installedByIdentifier.containsKey(pack.metadata.identifier)
            val options = (if (allowRuntimeChanges) {
                DlcPackInstaller.InstallOptions.applyConfirmedRuntimeChanges()
            } else {
                DlcPackInstaller.InstallOptions.strict()
            })
                .withCancelChecker { cancelRequested }
                .withProgressListener { message, progress ->
                    updateOperationProgress(operationStatusFor(displayMode, message), normalizePhaseProgress(installOffset, installSpan, progress), operationDetailFor(message))
                }
            installer.install(pack, replace, options)
        } finally {
            DlcPackArchive.deleteRecursive(staging)
        }
    }

    private fun checkCanceled() {
        if (cancelRequested) {
            throw DlcDownloadService.DownloadCanceledException("canceled")
        }
    }

    private fun normalizePhaseProgress(offset: Float, span: Float, progress: Float): Float {
        return if (progress < 0f) -1f else offset + progress.coerceIn(0f, 1f) * span
    }

    private fun operationStatusFor(mode: OperationDisplayMode, fallback: String? = null): Component {
        if (fallback == "dlc_manager.pack.selecting_source") {
            return DlcTextCompat.translatable("dlc_manager.pack.selecting_source")
        }
        return when (mode) {
            OperationDisplayMode.UNINSTALLING -> DlcTextCompat.translatable("dlc_manager.pack.operation_uninstalling")
            OperationDisplayMode.INSTALLING -> DlcTextCompat.translatable("dlc_manager.pack.operation_installing")
            OperationDisplayMode.APPLYING -> DlcTextCompat.translatable("dlc_manager.pack.operation_applying")
        }
    }

    private fun describeFailure(ex: Throwable): String {
        val message = ex.message
        return if (message.isNullOrBlank()) ex.javaClass.simpleName else message
    }

    private fun begin(next: Operation, message: Component, fraction: Float = -1f) {
        operation = next
        progress.value = Progress(message, fraction)
        status = message
        refreshPage()
    }

    private fun finishBusy(message: Component, promptRestart: Boolean = false) {
        operation = Operation.Idle
        progress.value = Progress()
        status = message
        refreshEntries()
        refreshPage()
        if (promptRestart && Minecraft.getInstance().screen === this) showRestartPrompt()
    }

    private fun requestStop(stop: Stop) {
        if (operation is Operation.Paused) {
            finishBusy(DlcTextCompat.translatable("dlc_manager.pack.canceled"))
            return
        }
        if (operation !is Operation.Apply && operation != Operation.Import) return
        val message = DlcTextCompat.translatable(if (stop == Stop.PAUSE) "dlc_manager.pack.pausing" else "dlc_manager.pack.canceling")
        progress.update { it.copy(message = message, detail = null, stop = stop) }
        status = message
        refreshPage()
    }

    private fun showRestartPrompt() {
        val minecraft = Minecraft.getInstance()
        minecraft.setScreen(
            DlcConfirmScreen(
                { accepted -> if (accepted) minecraft.stop() else minecraft.setScreen(this) },
                DlcTextCompat.translatable("dlc_manager.title"),
                DlcTextCompat.translatable("dlc_manager.pack.restart_prompt"),
                DlcTextCompat.translatable("dlc_manager.restart_now"),
                DlcTextCompat.translatable("dlc_manager.restart_later"),
            )
        )
    }

    private fun onBackOrCancel() {
        if (busy) return
        if (hasPendingChanges()) {
            pendingInstalls.clear()
            pendingUninstalls.clear()
            currentArchiveOrder = entryArchiveOrder.toList()
            committedArchiveOrder = entryArchiveOrder.toList()
            saveLiveOrder(entryArchiveOrder)
            sortArchiveGroupsByCurrentOrder()
        }
        returnToParent()
    }

    private fun returnToParent() {
        operation = Operation.Idle
        progress.value = Progress()
        releaseIconTextures()
        Minecraft.getInstance().setScreen(parent)
    }

    fun selectPackVersion(identifier: String, versionKey: String) {
        val group = findGroup(identifier) ?: return
        val selected = group.versions.firstOrNull { it.key == versionKey } ?: return
        selectedVersionByIdentifier[identifier] = selected.key
        pendingInstalls.remove(identifier)
        pendingUninstalls.remove(identifier)
        archiveGroups = archiveGroups.map {
            if (it.identifier == identifier) it.copy(selectedVersionKey = selected.key) else it
        }
        refreshPage()
    }

    private fun refreshEntries() {
        val pendingInstallKeys = pendingInstalls.mapValues { it.value.key }
        releaseIconTextures()
        scanning = true
        previewLoader.load(DlcPaths.gameDir(), DlcPaths.dlcRoot(), packOrderPath(), Minecraft.getInstance(), { snapshot ->
            scanning = false
            if (Minecraft.getInstance().screen !== this) {
                controlsReady = false
            } else {
                applyPreviewSnapshot(snapshot, pendingInstallKeys)
                refreshPage()
            }
        }, { error ->
            scanning = false
            if (Minecraft.getInstance().screen !== this) {
                controlsReady = false
            } else {
                status = DlcTextCompat.translatable("dlc_manager.pack.read_failed", describeFailure(error))
                refreshPage()
            }
        })
    }

    private fun applyPreviewSnapshot(snapshot: DlcPackPreviewLoader.Snapshot, pendingInstallKeys: Map<String, String>) {
        if (snapshot.compatibilityError != null) {
            status = DlcTextCompat.translatable("dlc_manager.pack.auto_uninstall_failed", describeFailure(snapshot.compatibilityError))
        } else if (snapshot.uninstalled > 0) {
            status = DlcTextCompat.translatable("dlc_manager.pack.auto_uninstalled_incompatible", snapshot.uninstalled)
        }
        installedByIdentifier = snapshot.installed
        val scanned = groupArchiveEntries(snapshot.previews.map(::createPreviewEntry))
        val saved = snapshot.savedOrder
        val preserveCurrentOrder = currentArchiveOrder.isNotEmpty() && hasOrderChanges()
        val normalizedSaved = normalizeGroupOrder(saved, scanned)
        if (!orderSnapshotInitialized) {
            entryArchiveOrder = normalizedSaved.toList()
            orderSnapshotInitialized = true
        }
        committedArchiveOrder = if (preserveCurrentOrder) {
            normalizeGroupOrder(currentArchiveOrder, scanned)
        } else {
            normalizedSaved
        }
        if (!preserveCurrentOrder) {
            entryArchiveOrder = committedArchiveOrder.toList()
        }
        saveLiveOrder(committedArchiveOrder)
        currentArchiveOrder = committedArchiveOrder
        archiveGroups = scanned
        normalizeGroupSelections()
        sortArchiveGroupsByCurrentOrder()
        pendingInstalls.clear()
        for (group in archiveGroups) {
            val entry = group.displayEntry
            if (!isEntryCurrentlyInstalled(entry) && entry.key == pendingInstallKeys[entry.metadata.identifier]) {
                pendingInstalls[entry.metadata.identifier] = entry
            }
        }
        pendingUninstalls.retainAll(installedByIdentifier.keys)
    }

    private fun packOrderPath(): Path {
        return DlcPaths.migrateLegacyConfigFile("order.dc")
    }

    private fun saveLiveOrder(order: List<String>) {
        DlcPackOrder.save(packOrderPath(), order)
    }

    private fun archiveOrderPath(archive: Path): String {
        val packRoot = DlcPaths.dlcRoot().resolve("pack").toAbsolutePath().normalize()
        val normalized = archive.toAbsolutePath().normalize()
        return try {
            packRoot.relativize(normalized).toString().replace('\\', '/')
        } catch (_: IllegalArgumentException) {
            archive.fileName.toString()
        }
    }

    private fun collectArchiveKeys(groups: List<PackArchiveGroup>): List<String> {
        return groups.map { it.orderKey }
    }

    private fun sortArchiveGroupsByCurrentOrder() {
        val positions = currentArchiveOrder.withIndex().associate { it.value to it.index }
        archiveGroups = archiveGroups.sortedBy { positions[it.orderKey] ?: Int.MAX_VALUE }
    }

    private fun groupArchiveEntries(entries: List<PackArchiveEntry>): List<PackArchiveGroup> =
        entries.groupBy { it.metadata.identifier }.map { (identifier, entries) ->
            val versions = entries.sortedWith { a, b ->
                val compare = DlcPackMetadata.compareVersionStrings(b.metadata.version, a.metadata.version)
                if (compare != 0) compare else a.archiveOrderPath.compareTo(b.archiveOrderPath, ignoreCase = true)
            }
            val installed = installedByIdentifier[identifier]
            val orderEntry = versions.firstOrNull { it.metadata.version == installed?.version } ?: versions.first()
            val selected = selectedVersionByIdentifier[identifier]
            val display = versions.firstOrNull { it.key == selected || it.metadata.version == selected } ?: orderEntry
            PackArchiveGroup(identifier, versions, orderEntry.key, display.key)
        }

    private fun normalizeGroupSelections() {
        selectedVersionByIdentifier.clear()
        archiveGroups.associateTo(selectedVersionByIdentifier) { it.identifier to it.selectedVersionKey }
    }

    private fun normalizeGroupOrder(savedOrder: Collection<String>, groups: List<PackArchiveGroup>): List<String> {
        val keys = groups.associate { it.identifier to it.orderKey }
        return buildSet {
            for (key in savedOrder) keys[identifierFromOrderKey(key)]?.let(::add)
            addAll(keys.values)
        }.toList()
    }

    private fun orderKeyMatchesIdentifier(key: String, identifier: String): Boolean {
        return identifierFromOrderKey(key) == identifier
    }

    private fun identifierFromOrderKey(key: String?): String? {
        if (key.isNullOrBlank()) {
            return null
        }
        val hash = key.lastIndexOf('#')
        val at = key.lastIndexOf('@')
        if (hash < 0 || at <= hash + 1) {
            return null
        }
        return key.substring(hash + 1, at).takeIf { it.isNotBlank() }
    }

    private fun findGroup(identifier: String): PackArchiveGroup? {
        return archiveGroups.firstOrNull { it.identifier == identifier }
    }

    private fun createPreviewEntry(preview: DlcPackPreviewLoader.Preview): PackArchiveEntry {
        val lang = Minecraft.getInstance().options.languageCode
        val displayName = DlcTextFormatter.parse(preview.metadata.resolveDisplayName(lang))
        val description = DlcMarkdownRenderer.renderMarkdownComponent(preview.metadata.resolveDescription(lang))
        val authors = preview.metadata.authors.ifEmpty { listOf(DlcTextCompat.translatable("dlc_manager.pack.unknown_author").string) }
        return PackArchiveEntry(preview.archive, archiveOrderPath(preview.archive), preview.metadata, displayName, description, authors, loadIconTexture(preview.icon))
    }

    private fun loadIconTexture(icon: ByteArray?): Any? {
        if (icon == null) return null
        var image: NativeImage? = null
        return try {
            java.io.ByteArrayInputStream(icon).use { input ->
                image = NativeImage.read(input)
            }
            val loaded = image ?: return null
            iconTextureSerial += 1
            val texture = DlcScreenCompat.createDynamicTexture("dlc_pack_icon/$iconTextureSerial", loaded)
            image = null
            DlcScreenCompat.registerTexture(Minecraft.getInstance().textureManager, "dlc_pack_icon/$iconTextureSerial", texture)
        } catch (_: Exception) {
            image?.close()
            null
        }
    }

    private fun releaseIconTextures() {
        for (group in archiveGroups) {
            for (entry in group.versions) {
                entry.iconTexture?.let { DlcScreenCompat.releaseTexture(Minecraft.getInstance().textureManager, it) }
            }
        }
        archiveGroups = emptyList()
    }

    private fun hasPendingChanges(): Boolean = hasPackOperationChanges() || hasOrderChanges()

    private fun hasPackOperationChanges(): Boolean = pendingInstalls.isNotEmpty() || pendingUninstalls.isNotEmpty()

    private fun hasOrderChanges(): Boolean = currentArchiveOrder != entryArchiveOrder

    private fun updateOperationProgress(message: Component, fraction: Float, detail: Component? = null) {
        progress.update { if (it.stop == null) Progress(message, fraction, detail) else it }
    }

    private fun operationDetailFor(raw: String?): Component? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value == "dlc_manager.pack.selecting_source") return null
        return when {
            value.startsWith("Downloading ") -> DlcTextCompat.translatable("dlc_manager.pack.downloading_file", value.removePrefix("Downloading "))
            value.startsWith("Resolved ") -> DlcTextCompat.translatable("dlc_manager.pack.resolved_file", value.removePrefix("Resolved "))
            value.startsWith("Installing ") -> DlcTextCompat.translatable("dlc_manager.pack.installing", value.removePrefix("Installing "))
            value.startsWith("Uninstalling installed DLC items") -> DlcTextCompat.translatable("dlc_manager.pack.operation_uninstalling")
            value.startsWith("Uninstalling ") -> DlcTextCompat.translatable("dlc_manager.pack.uninstalling", value.removePrefix("Uninstalling "))
            value.startsWith("Restoring ") -> DlcTextCompat.translatable("dlc_manager.pack.restoring_file", value.removePrefix("Restoring "))
            value.startsWith("Preparing ") -> DlcTextCompat.translatable("dlc_manager.pack.preparing_pack", value.removePrefix("Preparing "))
            value.startsWith("Backing up ") -> DlcTextCompat.translatable("dlc_manager.pack.backing_up_pack", value.removePrefix("Backing up "))
            value == "Applying runtime changes" -> DlcTextCompat.translatable("dlc_manager.pack.applying_runtime")
            value == "Writing metadata" -> DlcTextCompat.translatable("dlc_manager.pack.writing_metadata")
            value.startsWith("Installed ") -> DlcTextCompat.translatable("dlc_manager.pack.installed_pack", value.removePrefix("Installed "))
            value.startsWith("Uninstalled ") -> DlcTextCompat.translatable("dlc_manager.pack.uninstalled_pack", value.removePrefix("Uninstalled "))
            value.startsWith("dlc_manager.") -> DlcTextCompat.translatable(value)
            else -> DlcTextFormatter.parse(value)
        }
    }

    override fun removed() {
        previewLoader.cancel()
        if (scanning) controlsReady = false
        scanning = false
        super.removed()
    }

    override fun shouldCloseOnEsc() = !busy || operation is Operation.Paused

    override fun onClose() {
        if (operation is Operation.Paused) returnToParent() else if (!busy) onBackOrCancel()
    }

    private class PackArchiveEntry(
        val archivePath: Path,
        val archiveOrderPath: String,
        val metadata: DlcPackMetadata,
        val displayName: Component,
        val description: Component,
        val authorNames: List<String>,
        val iconTexture: Any?,
    ) {
        val displayNameText: String = displayName.string.ifBlank { metadata.identifier }
        val key: String = archiveOrderPath + "#" + metadata.identifier + "@" + metadata.version
    }

    private data class PackArchiveGroup(
        val identifier: String,
        val versions: List<PackArchiveEntry>,
        val orderKey: String,
        val selectedVersionKey: String,
    ) {
        val displayEntry: PackArchiveEntry
            get() = versions.firstOrNull { it.key == selectedVersionKey } ?: versions.first()
    }

    private enum class OperationDisplayMode {
        APPLYING,
        INSTALLING,
        UNINSTALLING,
    }

    private val packAdapter = object : PackAdapter<PackArchiveGroup> {
        override fun details(group: PackArchiveGroup): PackDetails {
            val pack = group.displayEntry
            return PackDetails(pack.displayName, pack.description, pack.authorNames, pack.metadata.version, pack.iconTexture?.toString(), group.selectedVersionKey)
        }
        override fun versions(group: PackArchiveGroup): List<PackVersion> = group.versions.map { PackVersion(it.key, versionOptionLabel(it).string) }
        override fun actions(group: PackArchiveGroup): List<PackAction> = buildList {
            val pack = group.displayEntry
            add(PackAction(installButtonLabel(group).string, false) { toggleInstall(group) })
            add(PackAction(tr("dlc_manager.pack.delete"), true) { confirmDeleteArchive(group) })
            fun link(key: String, label: String) {
                if (!pack.metadata.links[key].isNullOrBlank()) {
                    add(PackAction(tr("dlc_manager.pack.$label"), false) { confirmOpenLink(pack, key) })
                }
            }
            link("issue", "feedback")
            link("sponsor", "support_author")
            link("homepage", "homepage")
        }
        override fun selectVersion(group: PackArchiveGroup, key: String) { selectPackVersion(group.identifier, key) }
        override fun move(index: Int, direction: Int) { moveEntry(index, direction) }
    }
    override fun canEditPacks(): Boolean = !busy && !scanning && DlcConfig.isPackFuncOn()

    private var controlsReady = false
    override fun buildPage() {
        if (!controlsReady) {
            controlsReady = true
            refreshEntries()
        }
        val list = section(null, null)
        val reading = tr("dlc_manager.pack.reading")
        live(content, { if (scanning) reading else status?.string }, "page-description")
        if (busy) {
            live(list, { progress.value.message?.string }, "section-title")
            live(list, { progress.value.detail?.string }, "page-description")
            progress(list) { progress.value.fraction.toDouble() }
            val current = operation
            if (current is Operation.Apply || current is Operation.Paused) {
                val paused = current is Operation.Paused
                val label = if (paused) "dlc_manager.pack.continue_install" else "dlc_manager.pack.pause_install"
                action(footer, tr(label)) {
                    if (current is Operation.Paused) startApplyPendingChanges(current.apply.allowRuntimeChanges, current.reinstall)
                    else requestStop(Stop.PAUSE)
                }.setEnabled(!scanning && !cancelRequested)
                action(footer, tr("dlc_manager.pack.cancel_install")) { requestStop(Stop.CANCEL) }
            } else {
                action(footer, tr("dlc_manager.pack.cancel")) { requestStop(Stop.CANCEL) }
                    .setEnabled(current == Operation.Import && !cancelRequested)
            }
            return
        }
        if (scanning) {
            action(footer, tr("dlc_manager.pack.back"), ::onBackOrCancel)
            return
        }
        val enabled = DlcConfig.isPackFuncOn()
        if (!enabled) text(list, tr("dlc_manager.pack.disabled"), "page-warning")
        if (archiveGroups.isEmpty()) text(list, tr("dlc_manager.ui.empty_packs"), "page-description")
        renderPackRows(list, archiveGroups, packAdapter)
        footerLeading.setAttribute("style", "display:flex")
        action(footerLeading, tr("dlc_manager.pack.import"), ::importPackArchive).setEnabled(enabled)
        action(footerLeading, tr("dlc_manager.pack.import_url")) {
            Minecraft.getInstance().setScreen(DlcPackUrlScreen(this))
        }.setEnabled(enabled)
        val pending = hasPendingChanges()
        if (pending) action(footer, tr("dlc_manager.pack.cancel_changes"), ::onBackOrCancel)
        action(footer, tr("dlc_manager.pack.apply"), ::applyPendingChanges).apply {
            getElement().setAttribute("class", "button primary")
            setEnabled(enabled && pending)
        }
        if (enabled && DlcRemoteManager.hasMissingDlcPacks()) {
            action(toolbar, tr("dlc_manager.pack.complete"), ::openCompletePacks)
        }
    }
}
