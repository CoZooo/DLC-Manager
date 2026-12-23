package com.cozooo.dlc_manager.local

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.client.remote.DlcRedirectEntry
import com.cozooo.dlc_manager.client.remote.DlcRedirectLoader
import com.cozooo.dlc_manager.core.DlcApplier
import com.cozooo.dlc_manager.core.DlcApplyMode
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.core.DlcScanner
import com.cozooo.dlc_manager.core.DlcStateConfig
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.DlcManagementFlow
import com.cozooo.dlc_manager.model.DlcManagementListModel
import com.cozooo.dlc_manager.model.DlcTogglePlanner
import com.cozooo.dlc_manager.model.TooltipText
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.shells.DlcManagementShellState
import com.cozooo.dlc_manager.ui.shells.DlcManagementShellView
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

@Stable
class LocalDlcManagementTab(
    private val scope: CoroutineScope,
    private val provider: DesktopPlatformProvider,
    private val modalController: ModalController,
    private val copyToClipboard: (String) -> Unit,
    private val capturePresetSnapshot: () -> Unit,
    private val restorePresetSnapshot: () -> Unit,
    private val resetPresetSnapshot: () -> Unit,
    private val applyPresetOwnedDlcOverrides: () -> Unit,
) {
    private val allItems = mutableListOf<DlcItem>()
    private var gameDirSelected = false
    private var loadedForCurrentGameDir = false
    var countText: String = ""
        private set

    private val flow = DlcManagementFlow(LocalFlowAdapter(), LocalPrompts())

    val shellState: DlcManagementShellState<DlcItem> = DlcManagementShellState(
        adapter = LocalAdapter(),
        onApply = ::applyAsync,
        onCancel = ::resetChanges,
        onEnableTargets = { flow.enable(it) },
        onDisableTargets = { flow.disable(it.toList()) },
    ).apply {
        available = false
        statusText = I18n.tr("dlc_manager.status.ready")
        redirectOpenHandler = ::confirmOpenRedirect
    }

    fun setGameDirSelected(selected: Boolean) {
        gameDirSelected = selected
        shellState.available = selected
    }

    fun onGameDirChanged() {
        gameDirSelected = true
        loadedForCurrentGameDir = false
        allItems.clear()
        shellState.available = true
        shellState.setItems(emptyList())
        shellState.setRedirects(emptyList())
        countText = ""
        shellState.statusText = I18n.tr("dlc_manager.local.game_dir_changed")
        scanAsync()
    }

    fun onTabSelected() {
        if (!gameDirSelected) return
        if (loadedForCurrentGameDir) {
            syncPresetOverridesIntoItems()
            refreshRowsAfterStateChange()
            return
        }
        scanAsync()
    }

    fun scanSelectedGameDir() = scanAsync()

    fun hasPendingChanges(): Boolean = shellState.hasPendingChanges()

    fun applyPendingChanges() {
        if (hasPendingChanges()) applyAsync()
    }

    fun cancelPendingChanges() = resetChanges()

    fun currentItemsSnapshot(): List<DlcItem> = allItems.toList()

    fun openDlcDirectory() {
        val roots = DlcConfig.getDlcRoots()
        if (roots.isEmpty()) {
            shellState.statusText = I18n.tr("dlc_manager.local.no_dlc_root")
            return
        }
        val dlcRoot = roots.first()
        if (!Files.exists(dlcRoot)) {
            shellState.statusText = I18n.tr("dlc_manager.local.dlc_dir_missing", dlcRoot)
            return
        }
        scope.launch {
            PlatformDesktop.openDirectory(dlcRoot).onFailure { ex ->
                shellState.statusText = I18n.tr("dlc_manager.status.open_failed", safeMessage(ex))
            }
        }
    }

    fun scanAsync() {
        if (!gameDirSelected) {
            shellState.statusText = I18n.tr("dlc_manager.status.select_game_dir")
            return
        }
        loadedForCurrentGameDir = true
        shellState.busy = true
        shellState.statusText = I18n.tr("dlc_manager.local.scanning")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val roots = DlcConfig.getDlcRoots()
                    val anyRootExists = roots.any { Files.exists(it) }
                    val scanned = DlcScanner().scan(true)
                    val redirects = loadVisibleRedirectEntries(roots)
                    val flat = buildList {
                        for (type in DlcType.entries) {
                            if (!isVisibleDlcType(type)) continue
                            scanned[type]?.filterNotNull()?.let(::addAll)
                        }
                    }
                    if (DlcConfig.isPresetFuncOn()) {
                        DlcPresetRuntimeState.reload()
                    } else {
                        DlcPresetRuntimeState.clearAll()
                    }
                    flat.forEach { item ->
                        DlcRuntimeState.ensureBaseline(item.getId(), item.isEnabled())
                        DlcRuntimeState.getOverride(item.getId())?.let { item.setEnabled(it) }
                    }
                    DlcRuntimeState.updateItemIndex(flat)
                    DlcPresetRuntimeState.applyOverridesToRuntime()
                    flat.forEach { item ->
                        DlcRuntimeState.getOverride(item.getId())?.let { item.setEnabled(it) }
                    }
                    Triple(flat, redirects, anyRootExists)
                }
            }
            shellState.busy = false
            result.onSuccess { (flat, redirects, anyRootExists) ->
                allItems.clear()
                allItems.addAll(flat)
                shellState.setItems(flat)
                shellState.setRedirects(redirects)
                countText = I18n.tr("dlc_manager.common.count_items", flat.size)
                shellState.statusText = when {
                    flat.isNotEmpty() -> I18n.tr("dlc_manager.local.scan_done")
                    anyRootExists -> I18n.tr("dlc_manager.local.no_dlc_items")
                    else -> I18n.tr("dlc_manager.local.no_dlc_dir")
                }
            }.onFailure { err ->
                shellState.statusText = I18n.tr("dlc_manager.local.scan_failed", safeMessage(err))
            }
        }
    }

    private fun applyAsync() {
        shellState.busy = true
        shellState.statusText = I18n.tr("dlc_manager.status.applying")
        val snapshot = allItems.toList()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val applyResult = DlcApplier.apply(snapshot, DlcApplyMode.RESTART_ONLY)
                    DlcStateConfig.save()
                    if (DlcConfig.isPresetFuncOn()) {
                        DlcPresetRuntimeState.syncStatusFromRuntime()
                        resetPresetSnapshot()
                    }
                    snapshot.forEach { item ->
                        DlcRuntimeState.updateBaseline(item.getId(), item.isEnabled())
                        DlcRuntimeState.clearOverride(item.getId())
                    }
                    applyResult
                }
            }
            shellState.busy = false
            result.onSuccess { applyResult ->
                shellState.commitCurrentState()
                val failures = applyResult.messages().orEmpty().filter { it.startsWith("Failed to ") }
                val msg = buildString {
                    append(I18n.tr("dlc_manager.status.apply_done"))
                    if (failures.isNotEmpty()) {
                        append(I18n.tr("dlc_manager.status.message_count_suffix", failures.size))
                    }
                }
                shellState.statusText = msg
                shellState.statusTooltip = failures.joinToString("\n")
            }.onFailure { err ->
                shellState.statusText = I18n.tr("dlc_manager.status.apply_failed", safeMessage(err))
            }
        }
    }

    private fun resetChanges() {
        restorePresetSnapshot()
        allItems.forEach { item ->
            val enabled = DlcRuntimeState.getBaselineEnabled(item.getId()) ?: item.isEnabled()
            item.setEnabled(enabled)
        }
        DlcRuntimeState.clearOverrides()
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.syncStatusFromRuntime()
        }
        shellState.resetChanges()
        shellState.statusText = I18n.tr("dlc_manager.local.cancel_done")
    }

    private fun refreshRowsAfterStateChange() {
        capturePresetSnapshot()
        allItems.forEach { it.setDirty(shellState.model.isDirty(it)) }
        shellState.refreshRows()
    }

    private fun syncPresetOverridesIntoItems() {
        if (!DlcConfig.isPresetFuncOn()) return
        capturePresetSnapshot()
        DlcPresetRuntimeState.applyOverridesToRuntime()
        applyPresetOwnedDlcOverrides()
        allItems.forEach { item ->
            val id = item.getId()
            if (!id.isNullOrBlank()) {
                DlcRuntimeState.getOverride(id)?.let { item.setEnabled(it) }
            }
        }
    }

    private fun isVisibleDlcType(type: DlcType): Boolean =
        type != DlcType.DLC_PACK && (type != DlcType.TACZ_PACK || provider.hasTaczSupportJar())

    private fun loadVisibleRedirectEntries(roots: List<Path>): List<DlcRedirectEntry> {
        val lang = DlcPlatformServices.languageCode()
        return buildList {
            for (root in roots) {
                for (entry in DlcRedirectLoader.load(root)) {
                    if (!entry.isHidden() && entry.isAvailableFor(lang)) {
                        add(entry)
                    }
                }
            }
        }
    }

    private fun resolveGroupLabel(item: DlcItem): String {
        return runCatching {
            val source = item.getSourcePath() ?: return DlcManagementListModel.ROOT_GROUP
            val relative = DlcConfig.getDlcRoots()
                .firstOrNull { source.startsWith(it) }
                ?.relativize(source)?.toString()?.replace('\\', '/')
                ?: DlcPaths.gameDir().relativize(source).toString().replace('\\', '/')
            val slash = relative.lastIndexOf('/')
            if (slash <= 0) DlcManagementListModel.ROOT_GROUP else relative.substring(0, slash)
        }.getOrDefault(DlcManagementListModel.ROOT_GROUP)
    }

    private fun selectionId(item: DlcItem): String {
        item.getId()?.takeIf { it.isNotBlank() }?.let { return it }
        item.getIdentifier()?.takeIf { it.isNotBlank() }?.let { return it }
        return item.getSourcePath()?.toAbsolutePath()?.normalize()?.toString()
            ?: System.identityHashCode(item).toString()
    }

    private fun displayName(item: DlcItem): String {
        val localized = TooltipText.resolveLocalized(item.getDisplayNames())
        return localized.ifBlank { item.getName() ?: item.getId().orEmpty() }
    }

    private fun resolveDisplayName(identifier: String?): String {
        if (identifier.isNullOrBlank()) return ""
        val item = DlcRuntimeState.getItemByIdentifier(identifier) ?: return identifier
        return TooltipText.resolveLocalized(item.getDisplayNames()).ifBlank { identifier }
    }

    private fun hasOnlyResolvableDependencies(item: DlcItem): Boolean {
        val missing = DlcRuntimeState.collectMissingDependencyIdentifiers(item)
        return missing.all { DlcRuntimeState.getItemByIdentifier(it) != null }
    }

    private fun buildTooltip(item: DlcItem): String {
        val tip = StringBuilder()
        TooltipText.appendBlock(tip, TooltipText.resolveLocalized(item.getTooltips()))
        if (!item.getRedirectUrl().isNullOrBlank()) {
            TooltipText.appendBlock(tip, "§b${I18n.tr("dlc_manager.tooltip.double_click_redirect")}§r")
        }
        DlcPresetRuntimeState.getDlcBlockerNames(item.getIdentifier(), DlcPlatformServices.languageCode()).forEach { blocker ->
            TooltipText.appendBlock(tip, "§4${I18n.tr("dlc_manager.preset.conflict", blocker)}§r")
        }
        val missing = DlcRuntimeState.collectMissingDependencyIdentifiers(item)
        if (missing.isNotEmpty()) {
            TooltipText.appendBlock(tip, "§c${I18n.tr("dlc_manager.tooltip.missing_dependencies")}:§r")
            missing.forEach { TooltipText.appendLine(tip, resolveDisplayName(it)) }
        }
        val deps = collectDependencyNamesRecursive(item)
        if (deps.isNotEmpty()) {
            TooltipText.appendBlock(tip, "§6${I18n.tr("dlc_manager.tooltip.dependencies")}:§r")
            deps.forEach { TooltipText.appendLine(tip, resolveDisplayName(it)) }
        }
        if (item.getConflicts().isNotEmpty()) {
            TooltipText.appendBlock(tip, "§4${I18n.tr("dlc_manager.tooltip.conflicts")}:§r")
            item.getConflicts().forEach { TooltipText.appendLine(tip, resolveDisplayName(it)) }
        }
        return tip.toString()
    }

    private fun collectDependencyNamesRecursive(item: DlcItem): List<String> {
        val result = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        item.getDependencies().filter { it.isNotBlank() && result.add(it) }.forEach(queue::addLast)
        while (queue.isNotEmpty()) {
            val depItem = DlcRuntimeState.getItemByIdentifier(queue.removeFirst()) ?: continue
            depItem.getDependencies().filter { it.isNotBlank() && result.add(it) }.forEach(queue::addLast)
        }
        return result.toList()
    }

    private fun confirmOpenRedirect(entry: DlcRedirectEntry) {
        val url = entry.getRedirectUrl()?.takeIf { it.isNotBlank() } ?: return
        val notice = entry.resolveNotice(DlcPlatformServices.languageCode())
        confirmOpenRedirect(url, notice)
    }

    private fun confirmOpenRedirect(url: String, notice: String) {
        val message = buildString {
            append(I18n.tr("dlc_manager.redirect.prompt")).append('\n').append(url)
            if (notice.isNotBlank()) append("\n\n").append(notice)
        }
        modalController.openLink(
            title = I18n.tr("dlc_manager.redirect.title"),
            message = message,
            onCopy = {
                copyToClipboard(url)
                shellState.statusText = I18n.tr("dlc_manager.redirect.copied")
            },
            onOpen = {
                scope.launch {
                    PlatformDesktop.openUrl(url).onFailure { ex ->
                        shellState.statusText = I18n.tr("dlc_manager.status.open_failed", safeMessage(ex))
                    }
                }
            },
        )
    }

    private fun plannerItems(): List<DlcTogglePlanner.Item> = allItems.map { item ->
        DlcTogglePlanner.Item(
            id = item.getId().orEmpty(),
            identifier = item.getIdentifier(),
            enabled = item.isEnabled(),
            dependencies = item.getDependencies(),
            conflicts = item.getConflicts(),
            allowEnableByAll = item.AllowEnableByAll(),
            alarm = item.isAlarm(),
            hidden = item.isHidden(),
        )
    }

    private fun itemByIdentifier(identifier: String?): DlcItem? =
        if (identifier.isNullOrBlank()) null else allItems.firstOrNull { it.getIdentifier() == identifier }

    private fun safeMessage(t: Throwable): String = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName

    private inner class LocalAdapter : DlcManagementShellState.Adapter<DlcItem> {
        override fun id(item: DlcItem) = selectionId(item)
        override fun displayName(item: DlcItem) = this@LocalDlcManagementTab.displayName(item)
        override fun typeText(item: DlcItem) = item.getType()?.let { I18n.tr(it.getDisplayKey()) } ?: "?"
        override fun baselineEnabled(item: DlcItem) = DlcRuntimeState.getBaselineEnabled(item.getId()) ?: item.isEnabled()
        override fun effectiveEnabled(item: DlcItem) = item.isEnabled()
        override fun setEffectiveEnabled(item: DlcItem, enabled: Boolean) {
            item.setEnabled(enabled)
            DlcRuntimeState.setOverride(item.getId(), enabled)
        }
        override fun type(item: DlcItem) = item.getType()
        override fun folder(item: DlcItem) = resolveGroupLabel(item)
        override fun visibleType(type: DlcType) = isVisibleDlcType(type)
        override fun canEnable(item: DlcItem) =
            item.AllowEnableByAll() && hasOnlyResolvableDependencies(item) && !DlcPresetRuntimeState.isDlcBlocked(item.getIdentifier())
        override fun missingDependencies(item: DlcItem) = DlcRuntimeState.hasMissingDependencies(item)
        override fun blocked(item: DlcItem) = DlcPresetRuntimeState.isDlcBlocked(item.getIdentifier())
        override fun blockedText(item: DlcItem) =
            if (blocked(item)) I18n.tr("dlc_manager.preset.disabled_by_preset") else ""
        override fun tooltip(item: DlcItem) = buildTooltip(item)
        override fun openRedirect(item: DlcItem) {
            item.getRedirectUrl()?.takeIf { it.isNotBlank() }?.let { confirmOpenRedirect(it, "") }
        }
    }

    private inner class LocalFlowAdapter : DlcManagementFlow.Adapter<DlcItem> {
        override fun allItems() = allItems.toList()
        override fun id(item: DlcItem) = selectionId(item)
        override fun identifier(item: DlcItem) = item.getIdentifier().orEmpty()
        override fun displayName(item: DlcItem) = this@LocalDlcManagementTab.displayName(item)
        override fun alarm(item: DlcItem) = item.isAlarm()
        override fun conflictFilterKey(item: DlcItem) = identifier(item)

        override fun collectConflicts(targets: List<DlcItem>): DlcManagementFlow.ConflictBatch<DlcItem> {
            val result = DlcRuntimeState.collectConflicts(targets)
            val lines = result.getLines().mapNotNull { line ->
                val left = itemByIdentifier(line.getLeftName()) ?: return@mapNotNull null
                val right = itemByIdentifier(line.getRightName()) ?: return@mapNotNull null
                DlcManagementFlow.ConflictLine(
                    left = left,
                    right = right,
                    leftKey = line.getLeftName(),
                    rightKey = line.getRightName(),
                    leftDisplayName = resolveDisplayName(line.getLeftName()),
                    rightDisplayName = resolveDisplayName(line.getRightName()),
                )
            }
            return DlcManagementFlow.ConflictBatch(lines)
        }

        override fun collectMissingDependencies(targets: List<DlcItem>): DlcManagementFlow.DependencyBatch<DlcItem> {
            val result = DlcRuntimeState.collectMissingDependencies(targets)
            val lines = result.getLines().mapNotNull { line ->
                val item = itemByIdentifier(line.getItemName()) ?: return@mapNotNull null
                val dep = itemByIdentifier(line.getDependencyName()) ?: return@mapNotNull null
                DlcManagementFlow.DependencyLine(
                    item = item,
                    dependency = dep,
                    itemDisplayName = resolveDisplayName(line.getItemName()),
                    dependencyDisplayName = resolveDisplayName(line.getDependencyName()),
                )
            }
            return DlcManagementFlow.DependencyBatch(lines, result.getItemsToEnable())
        }

        override fun planDisable(targets: List<DlcItem>): List<DlcItem> {
            val ids = DlcTogglePlanner.planDisable(plannerItems(), targets.mapNotNull { it.getId()?.takeIf(String::isNotBlank) })
            val byId = allItems.associateBy { it.getId() }
            return ids.mapNotNull { byId[it] }
        }

        override fun applyEnabled(items: List<DlcItem>, enabled: Boolean) {
            items.forEach { item ->
                item.setEnabled(enabled)
                DlcRuntimeState.setOverride(item.getId(), enabled)
            }
        }

        override fun clearSelection() = shellState.model.clearSelection()
        override fun refreshRows() = refreshRowsAfterStateChange()
    }

    private inner class LocalPrompts : DlcManagementFlow.Prompts<DlcItem> {
        override fun showConflict(lines: List<DlcManagementFlow.ConflictLine<DlcItem>>, skipConflictingTargets: () -> Unit) {
            val msg = lines.joinToString("\n") { "${it.leftDisplayName} <-> ${it.rightDisplayName}" }
            modalController.confirm(
                title = I18n.tr("dlc_manager.batch.conflicts_title"),
                message = msg,
                confirmText = I18n.tr("dlc_manager.batch.conflicts_skip_enable"),
                cancelText = I18n.tr("dlc_manager.common.cancel"),
                onConfirm = skipConflictingTargets,
            )
        }

        override fun showDependencies(lines: List<DlcManagementFlow.DependencyLine<DlcItem>>, enableDependencies: () -> Unit) {
            val msg = lines.joinToString("\n") { "${it.itemDisplayName} -> ${it.dependencyDisplayName}" }
            modalController.confirm(
                title = I18n.tr("dlc_manager.batch.dependencies_title"),
                message = msg,
                confirmText = I18n.tr("dlc_manager.batch.enable_deps", I18n.tr("dlc_manager.scope.group")),
                cancelText = I18n.tr("dlc_manager.common.cancel"),
                onConfirm = enableDependencies,
            )
        }

        override fun showAlarm(items: List<DlcItem>, confirm: () -> Unit) {
            val msg = items.joinToString("\n\n") { it.getName() ?: it.getIdentifier().orEmpty() }
            modalController.confirm(
                title = I18n.tr("dlc_manager.alarm.title"),
                message = msg,
                onConfirm = confirm,
            )
        }
    }
}

@Composable
fun LocalDlcManagementTabView(tab: LocalDlcManagementTab) {
    val state = tab.shellState
    DlcManagementShellView(
        state = state,
        topLeading = {
            DlcButton(
                text = tr("dlc_manager.local.scan_dlc"),
                variant = ButtonVariant.PRIMARY,
                enabled = state.available && !state.busy,
                onClick = tab::scanAsync,
            )
            DlcButton(
                text = tr("dlc_manager.local.open_dlc_dir"),
                enabled = state.available,
                onClick = tab::openDlcDirectory,
            )
            if (tab.countText.isNotBlank()) {
                Text(tab.countText, style = LocalDlcTextStyles.current.muted)
            }
        },
    )
}
