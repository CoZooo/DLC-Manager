package com.cozooo.dlc_manager.server

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import com.cozooo.dlc_manager.client.preset.DlcPresetEntry
import com.cozooo.dlc_manager.client.remote.DlcRedirectEntry
import com.cozooo.dlc_manager.client.server.DlcServerItem
import com.cozooo.dlc_manager.client.server.DlcServerRedirectItem
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.DlcManagementFlow
import com.cozooo.dlc_manager.model.DlcManagementListModel
import com.cozooo.dlc_manager.model.DlcTogglePlanner
import com.cozooo.dlc_manager.model.PresetResolver
import com.cozooo.dlc_manager.model.TooltipText
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.shells.DlcManagementShellState
import com.cozooo.dlc_manager.ui.shells.DlcManagementShellView
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.coroutines.launch
import java.util.Locale

@Stable
class ServerDlcManagementTab(
    private val store: ServerConnectionStore,
    private val modalController: ModalController,
    private val copyToClipboard: (String) -> Unit,
) {
    private val adapter = RemoteDlcAdapter()
    private val flow = DlcManagementFlow(RemoteDlcFlowAdapter(), RemoteDlcPrompts())
    private var loadedForCurrentConnection = false
    private val presetAppliedIdentifiers = LinkedHashSet<String>()

    val shellState: DlcManagementShellState<DlcServerItem> = DlcManagementShellState(
        adapter = adapter,
        onApply = ::applyChanges,
        onCancel = ::cancelChanges,
        onEnableTargets = { flow.enable(it) },
        onDisableTargets = { flow.disable(it.toList()) },
    ).apply {
        available = store.isConnected
        statusText = I18n.tr("dlc_manager.status.disconnected")
        redirectOpenHandler = ::confirmOpenRedirect
    }

    init {
        store.scope.launch {
            store.connected.collect { connected ->
                clearConnectionState(connected)
            }
        }
    }

    fun onTabSelected() {
        if (!loadedForCurrentConnection && store.isConnected) {
            refreshList()
        }
    }

    fun hasPendingChanges(): Boolean = shellState.hasPendingChanges()
    fun applyPendingChanges() = applyChanges()
    fun cancelPendingChanges() = cancelChanges()

    fun currentItemsSnapshot(): List<DlcServerItem> = ensureItemsLoadedFromConnectionSnapshot()

    fun itemByIdentifier(identifier: String?): DlcServerItem? {
        if (identifier.isNullOrBlank()) return null
        val key = PresetResolver.normalizeIdentifier(identifier)
        return ensureItemsLoadedFromConnectionSnapshot().firstOrNull { item ->
            item.identifier != null && key == PresetResolver.normalizeIdentifier(item.identifier)
        }
    }

    fun applyPresetOverrides(presets: List<DlcPresetEntry>, enabledPresetIds: Set<String>): Boolean {
        if (!store.isConnected) return false
        val current = ensureItemsLoadedFromConnectionSnapshot()
        if (current.isEmpty()) return false
        val presetsById = PresetResolver.byId(presets)
        val desiredEnable = LinkedHashSet<String>()
        var desiredDisable = LinkedHashSet<String>()
        enabledPresetIds.forEach { presetId ->
            if (presetId.isBlank() || presetId !in presetsById) return@forEach
            desiredEnable.addAll(PresetResolver.resolveEnableIdentifiers(presetId, presetsById) { itemByIdentifier(it) != null })
            desiredDisable.addAll(PresetResolver.resolveConflictIdentifiers(presetId, presetsById) { itemByIdentifier(it) != null })
        }
        desiredDisable.addAll(collectInfoConflictIdentifiers(desiredEnable))
        desiredDisable = expandDisabledByDependents(desiredDisable)
        desiredEnable.removeAll(desiredDisable)

        val desiredAll = LinkedHashSet(desiredEnable).apply { addAll(desiredDisable) }
        val toRestore = LinkedHashSet(presetAppliedIdentifiers).apply { removeAll(desiredAll) }

        desiredEnable.forEach { itemByIdentifier(it)?.enabled = true }
        desiredDisable.forEach { itemByIdentifier(it)?.enabled = false }
        toRestore.forEach { identifier ->
            itemByIdentifier(identifier)?.let { it.enabled = adapter.baselineEnabled(it) }
        }
        presetAppliedIdentifiers.clear()
        presetAppliedIdentifiers.addAll(desiredAll)
        shellState.refreshRows()
        shellState.statusText = I18n.tr("dlc_manager.pending.apply")
        return shellState.hasPendingChanges()
    }

    fun refreshList() {
        if (!store.isConnected) {
            shellState.statusText = I18n.tr("dlc_manager.status.disconnected")
            return
        }
        shellState.statusText = I18n.tr("dlc_manager.status.loading")
        shellState.busy = true
        store.runAsync(
            action = { store.fetchList(it) },
            onSuccess = { info ->
                shellState.busy = false
                loadedForCurrentConnection = true
                store.rememberServerInfo(info)
                adapter.resetBaseline(info.items)
                shellState.setItems(info.items)
                shellState.setRedirects(toRedirectEntries(info.redirects))
                shellState.statusText = I18n.tr("dlc_manager.common.count_items", info.items.size)
            },
            onError = { err ->
                shellState.busy = false
                shellState.statusText = I18n.tr("dlc_manager.status.load_failed", ServerConnectionStore.safeMessage(err))
            },
        )
    }

    private fun clearConnectionState(connected: Boolean) {
        loadedForCurrentConnection = false
        presetAppliedIdentifiers.clear()
        adapter.resetBaseline(emptyList())
        shellState.setItems(emptyList())
        shellState.setRedirects(emptyList())
        shellState.busy = false
        shellState.available = connected
        shellState.statusText = I18n.tr(
            if (connected) "dlc_manager.status.no_data" else "dlc_manager.status.disconnected",
        )
    }

    private fun ensureItemsLoadedFromConnectionSnapshot(): List<DlcServerItem> {
        if (shellState.items.isNotEmpty()) return shellState.items.toList()
        val info = store.lastServerInfo.value
        if (info != null && info.items.isNotEmpty()) {
            adapter.resetBaseline(info.items)
            shellState.setItems(info.items)
            shellState.setRedirects(toRedirectEntries(info.redirects))
            loadedForCurrentConnection = true
        }
        return shellState.items.toList()
    }

    private fun collectInfoConflictIdentifiers(enabledIdentifiers: Set<String>): Set<String> = buildSet {
        for (identifier in enabledIdentifiers) {
            val item = itemByIdentifier(identifier) ?: continue
            for (conflict in item.conflicts) {
                val key = PresetResolver.normalizeIdentifier(conflict)
                if (key.isNotBlank() && !containsIdentifier(enabledIdentifiers, key)) add(conflict)
            }
        }
    }

    private fun expandDisabledByDependents(disabledIdentifiers: Set<String>): LinkedHashSet<String> {
        val expanded = LinkedHashSet<String>()
        val queue = ArrayDeque<DlcServerItem>()
        for (identifier in disabledIdentifiers) {
            val item = itemByIdentifier(identifier) ?: continue
            val itemId = item.identifier ?: continue
            if (expanded.add(itemId)) queue.addLast(item)
        }
        val all = ensureItemsLoadedFromConnectionSnapshot()
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val currentId = PresetResolver.normalizeIdentifier(current.identifier)
            if (currentId.isBlank()) continue
            for (candidate in all) {
                val candId = candidate.identifier ?: continue
                if (candidate.dependencies.any { PresetResolver.normalizeIdentifier(it) == currentId } && expanded.add(candId)) {
                    queue.addLast(candidate)
                }
            }
        }
        return expanded
    }

    private fun containsIdentifier(identifiers: Set<String>, normalized: String): Boolean =
        normalized.isNotBlank() && identifiers.any { PresetResolver.normalizeIdentifier(it) == normalized }

    private fun applyChanges() {
        val changed = shellState.changedItems().toList()
        if (changed.isEmpty()) return
        shellState.statusText = I18n.tr("dlc_manager.status.applying")
        shellState.busy = true
        store.runAsync(
            action = { session ->
                changed.forEach { store.setEnabled(session, it.id, it.enabled) }
                store.applyWithMessages(session)
            },
            onSuccess = { outcome ->
                shellState.busy = false
                adapter.commitBaseline(changed)
                shellState.commitCurrentState()
                shellState.statusText = I18n.tr(
                    if (outcome.requiresRestart) "dlc_manager.server.applied_restart" else "dlc_manager.server.applied",
                )
            },
            onError = { err ->
                shellState.busy = false
                shellState.statusText = I18n.tr("dlc_manager.status.apply_failed", ServerConnectionStore.safeMessage(err))
            },
        )
    }

    private fun cancelChanges() {
        shellState.resetChanges()
        shellState.statusText = I18n.tr("dlc_manager.local.cancel_done")
    }

    private fun confirmOpenRedirect(entry: DlcRedirectEntry) {
        val url = entry.getRedirectUrl()?.takeIf { it.isNotBlank() } ?: return
        confirmOpenRedirect(url, entry.resolveNotice(DlcPlatformServices.languageCode()).orEmpty())
    }

    private fun confirmOpenRedirect(url: String, notice: String) {
        val message = buildString {
            append(I18n.tr("dlc_manager.redirect.prompt")).append('\n').append(url)
            if (notice.isNotBlank()) append("\n\n").append(notice)
        }
        modalController.show(
            com.cozooo.dlc_manager.ui.components.ModalContent.Dialog(
                title = I18n.tr("dlc_manager.redirect.title"),
                message = message,
                richText = true,
                actions = listOf(
                    com.cozooo.dlc_manager.ui.components.ModalAction(I18n.tr("dlc_manager.common.cancel")) {},
                    com.cozooo.dlc_manager.ui.components.ModalAction(I18n.tr("dlc_manager.redirect.copy")) {
                        copyToClipboard(url)
                        shellState.statusText = I18n.tr("dlc_manager.redirect.copied")
                    },
                    com.cozooo.dlc_manager.ui.components.ModalAction(I18n.tr("dlc_manager.redirect.open"), ButtonVariant.PRIMARY) {
                        store.scope.launch {
                            PlatformDesktop.openUrl(url).onFailure { err ->
                                shellState.statusText = I18n.tr("dlc_manager.status.open_failed", ServerConnectionStore.safeMessage(err))
                            }
                        }
                    },
                ),
            ),
        )
    }

    private fun plannerItems(source: List<DlcServerItem>): List<DlcTogglePlanner.Item> =
        source.map {
            DlcTogglePlanner.Item(
                id = it.id.orEmpty(),
                identifier = it.identifier,
                enabled = it.enabled,
                dependencies = it.dependencies,
                conflicts = it.conflicts,
                allowEnableByAll = it.allowEnableByAll,
                alarm = it.alarm,
                hidden = it.hidden,
            )
        }

    private fun itemById(id: String?): DlcServerItem? =
        if (id == null) null else shellState.items.firstOrNull { it.id == id }

    private fun itemByIdOrIdentifier(value: String?): DlcServerItem? {
        if (value == null) return null
        val normalized = PresetResolver.normalizeIdentifier(value)
        return shellState.items.firstOrNull { item ->
            value == item.id || (normalized.isNotBlank() && normalized == PresetResolver.normalizeIdentifier(item.identifier))
        }
    }

    private fun displayNameById(id: String?): String =
        itemByIdOrIdentifier(id)?.let(::serverDisplayName) ?: id.orEmpty()

    private fun serverDisplayName(item: DlcServerItem): String =
        TooltipText.resolveLocalized(item.displayNames).takeIf { it.isNotBlank() }
            ?: item.name?.takeIf { it.isNotBlank() }
            ?: item.identifier?.takeIf { it.isNotBlank() }
            ?: item.id.orEmpty()

    private fun toRedirectEntries(source: List<DlcServerRedirectItem>): List<DlcRedirectEntry> =
        source.mapNotNull { item ->
            val url = item.redirectUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            DlcRedirectEntry().apply {
                setRedirectUrl(url)
                setFallbackName(item.fallbackName)
                getDisplayNames().putAll(item.displayNames)
                getNotices().putAll(item.notices)
                getTips().putAll(item.tips)
            }
        }

    private inner class RemoteDlcAdapter : DlcManagementShellState.Adapter<DlcServerItem> {
        private val baseline = LinkedHashMap<String, Boolean>()

        fun resetBaseline(items: List<DlcServerItem>) {
            baseline.clear()
            items.forEach { item -> baseline[id(item)] = item.baselineEnabled ?: item.enabled }
        }

        fun commitBaseline(items: List<DlcServerItem>) {
            items.forEach { item -> baseline[id(item)] = item.enabled }
        }

        override fun id(item: DlcServerItem) = item.id.orEmpty()
        override fun displayName(item: DlcServerItem) = serverDisplayName(item)

        override fun type(item: DlcServerItem): DlcType? {
            val raw = item.type?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return runCatching { DlcType.valueOf(raw.uppercase(Locale.ROOT)) }.getOrNull()
        }

        override fun typeText(item: DlcServerItem): String =
            type(item)?.let { I18n.tr(it.getDisplayKey()) } ?: item.type?.takeIf { it.isNotBlank() } ?: "?"

        override fun visibleType(type: DlcType): Boolean {
            val info = store.lastServerInfo.value
            return type != DlcType.DLC_PACK && (type != DlcType.TACZ_PACK || info?.hasTaczMod == true)
        }

        override fun folder(item: DlcServerItem): String =
            item.path?.takeIf { it.isNotBlank() }?.replace('\\', '/') ?: DlcManagementListModel.ROOT_GROUP

        override fun baselineEnabled(item: DlcServerItem) = baseline[id(item)] == true
        override fun effectiveEnabled(item: DlcServerItem) = item.enabled
        override fun setEffectiveEnabled(item: DlcServerItem, enabled: Boolean) {
            item.enabled = enabled
        }

        override fun missingDependencies(item: DlcServerItem) = missingDependencyIdentifiers(item).isNotEmpty()
        override fun blocked(item: DlcServerItem) = item.presetBlocked
        override fun blockedText(item: DlcServerItem) =
            if (item.presetBlocked) I18n.tr("dlc_manager.preset.disabled_by_preset") else ""
        override fun canEnable(item: DlcServerItem) =
            item.allowEnableByAll && !missingDependencies(item) && !blocked(item)

        override fun tooltip(item: DlcServerItem): String = buildString {
            TooltipText.appendBlock(this, TooltipText.resolveLocalized(item.tips))
            if (!item.redirectUrl.isNullOrBlank()) {
                TooltipText.appendBlock(this, "§b${I18n.tr("dlc_manager.tooltip.double_click_redirect")}§r")
            }
            item.presetBlockers.forEach { blocker ->
                TooltipText.appendBlock(this, "§4${I18n.tr("dlc_manager.preset.conflict", blocker)}§r")
            }
            val missing = missingDependencyIdentifiers(item)
            if (missing.isNotEmpty()) {
                TooltipText.appendBlock(this, "§c${I18n.tr("dlc_manager.tooltip.missing_dependencies")}:§r")
                missing.forEach { TooltipText.appendLine(this, dependencyDisplayName(it)) }
            }
            val deps = dependencyIdentifiersRecursive(item)
            if (deps.isNotEmpty()) {
                TooltipText.appendBlock(this, "§6${I18n.tr("dlc_manager.tooltip.dependencies")}:§r")
                deps.forEach { TooltipText.appendLine(this, dependencyDisplayName(it)) }
            }
            if (item.conflicts.isNotEmpty()) {
                TooltipText.appendBlock(this, "§4${I18n.tr("dlc_manager.tooltip.conflicts")}:§r")
                item.conflicts.forEach { TooltipText.appendLine(this, dependencyDisplayName(it)) }
            }
        }

        override fun openRedirect(item: DlcServerItem) {
            item.redirectUrl?.takeIf { it.isNotBlank() }?.let { confirmOpenRedirect(it, "") }
        }

        private fun missingDependencyIdentifiers(item: DlcServerItem): List<String> =
            dependencyIdentifiersRecursive(item).filter { itemByIdentifier(it) == null }

        private fun dependencyIdentifiersRecursive(item: DlcServerItem): List<String> {
            if (item.dependencies.isEmpty()) return emptyList()
            val result = LinkedHashSet<String>()
            val queue = ArrayDeque(item.dependencies)
            while (queue.isNotEmpty()) {
                val identifier = queue.removeFirst()
                if (identifier.isBlank() || !result.add(identifier)) continue
                itemByIdentifier(identifier)?.dependencies?.let(queue::addAll)
            }
            return result.toList()
        }

        private fun dependencyDisplayName(identifier: String): String =
            itemByIdOrIdentifier(identifier)?.let(::displayName) ?: identifier
    }

    private inner class RemoteDlcFlowAdapter : DlcManagementFlow.Adapter<DlcServerItem> {
        override fun allItems() = shellState.items.toList()
        override fun id(item: DlcServerItem) = adapter.id(item)
        override fun identifier(item: DlcServerItem) = item.identifier.orEmpty()
        override fun displayName(item: DlcServerItem) = adapter.displayName(item)
        override fun alarm(item: DlcServerItem) = item.alarm
        override fun conflictFilterKey(item: DlcServerItem) =
            item.identifier?.takeIf { it.isNotBlank() } ?: id(item)

        override fun collectConflicts(targets: List<DlcServerItem>): DlcManagementFlow.ConflictBatch<DlcServerItem> {
            val conflicts = DlcTogglePlanner.planEnable(plannerItems(allItems()), targets.mapNotNull { it.id?.takeIf(String::isNotBlank) }).conflicts
            val lines = conflicts.mapNotNull { conflict ->
                val left = itemById(conflict.leftId) ?: return@mapNotNull null
                val right = itemById(conflict.rightId) ?: return@mapNotNull null
                DlcManagementFlow.ConflictLine(
                    left = left,
                    right = right,
                    leftKey = left.identifier?.takeIf { it.isNotBlank() } ?: conflict.leftId,
                    rightKey = right.identifier?.takeIf { it.isNotBlank() } ?: conflict.rightId,
                    leftDisplayName = displayNameById(conflict.leftId),
                    rightDisplayName = displayNameById(conflict.rightId),
                )
            }
            return DlcManagementFlow.ConflictBatch(lines)
        }

        override fun collectMissingDependencies(targets: List<DlcServerItem>): DlcManagementFlow.DependencyBatch<DlcServerItem> {
            val plan = DlcTogglePlanner.planEnable(plannerItems(allItems()), targets.mapNotNull { it.id?.takeIf(String::isNotBlank) })
            val depIds = LinkedHashSet<String>()
            val lines = plan.dependencies.mapNotNull { dep ->
                depIds.add(dep.dependencyId)
                val item = itemById(dep.itemId) ?: return@mapNotNull null
                val dependency = itemById(dep.dependencyId) ?: return@mapNotNull null
                DlcManagementFlow.DependencyLine(
                    item = item,
                    dependency = dependency,
                    itemDisplayName = displayNameById(dep.itemId),
                    dependencyDisplayName = displayNameById(dep.dependencyId),
                )
            }
            return DlcManagementFlow.DependencyBatch(lines, depIds.mapNotNull(::itemById))
        }

        override fun planDisable(targets: List<DlcServerItem>): List<DlcServerItem> =
            DlcTogglePlanner.planDisable(plannerItems(allItems()), targets.mapNotNull { it.id?.takeIf(String::isNotBlank) })
                .mapNotNull(::itemById)

        override fun applyEnabled(items: List<DlcServerItem>, enabled: Boolean) {
            items.forEach { adapter.setEffectiveEnabled(it, enabled) }
        }

        override fun clearSelection() = shellState.model.clearSelection()
        override fun refreshRows() = shellState.refreshRows()
    }

    private inner class RemoteDlcPrompts : DlcManagementFlow.Prompts<DlcServerItem> {
        override fun showConflict(lines: List<DlcManagementFlow.ConflictLine<DlcServerItem>>, skipConflictingTargets: () -> Unit) {
            val message = lines.joinToString("\n") { "${it.leftDisplayName} <-> ${it.rightDisplayName}" }
            modalController.confirm(
                title = I18n.tr("dlc_manager.batch.conflicts_title"),
                message = message,
                confirmText = I18n.tr("dlc_manager.batch.conflicts_skip_enable"),
                cancelText = I18n.tr("dlc_manager.common.cancel"),
                onConfirm = skipConflictingTargets,
            )
        }

        override fun showDependencies(lines: List<DlcManagementFlow.DependencyLine<DlcServerItem>>, enableDependencies: () -> Unit) {
            val message = lines.joinToString("\n") { "${it.itemDisplayName} -> ${it.dependencyDisplayName}" }
            modalController.confirm(
                title = I18n.tr("dlc_manager.batch.dependencies_title"),
                message = message,
                confirmText = I18n.tr("dlc_manager.batch.enable_deps", I18n.tr("dlc_manager.scope.group")),
                cancelText = I18n.tr("dlc_manager.common.cancel"),
                onConfirm = enableDependencies,
            )
        }

        override fun showAlarm(items: List<DlcServerItem>, confirm: () -> Unit) {
            val message = items.joinToString("\n\n") { adapter.displayName(it) }
            modalController.confirm(
                title = I18n.tr("dlc_manager.alarm.title"),
                message = message,
                confirmText = I18n.tr("dlc_manager.confirm_yes"),
                cancelText = I18n.tr("dlc_manager.confirm_no"),
                onConfirm = confirm,
            )
        }
    }
}

@Composable
fun ServerDlcManagementTabView(tab: ServerDlcManagementTab) {
    DlcManagementShellView(
        state = tab.shellState,
        topLeading = {
            DlcButton(
                text = tr("dlc_manager.local.scan_dlc"),
                variant = ButtonVariant.PRIMARY,
                enabled = tab.shellState.available && !tab.shellState.busy,
                onClick = tab::refreshList,
            )
            Text(tab.shellState.statusText, style = LocalDlcTextStyles.current.muted)
        },
    )
}
