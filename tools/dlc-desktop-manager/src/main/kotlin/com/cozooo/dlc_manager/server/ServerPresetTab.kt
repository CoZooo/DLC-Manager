package com.cozooo.dlc_manager.server

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import com.cozooo.dlc_manager.client.preset.DlcPresetEntry
import com.cozooo.dlc_manager.client.preset.DlcPresetStatus
import com.cozooo.dlc_manager.client.server.DlcServerItem
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.model.PresetFlow
import com.cozooo.dlc_manager.model.PresetResolver
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.shells.PresetShellState
import com.cozooo.dlc_manager.ui.shells.PresetShellView
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.coroutines.launch

@Stable
class ServerPresetTab(
    private val store: ServerConnectionStore,
    private val modalController: ModalController,
    private val dlcTabProvider: () -> ServerDlcManagementTab?,
    private val onGoToServerDlcTab: () -> Unit,
) {
    private val serverPresets = mutableListOf<DlcPresetEntry>()
    private val serverEnabledPresetIds = LinkedHashSet<String>()

    val shellState: PresetShellState<DlcPresetEntry> = PresetShellState(
        scope = store.scope,
        modalController = modalController,
        adapter = ServerPresetAdapter(),
    )

    init {
        store.scope.launch {
            store.connected.collect { connected ->
                serverPresets.clear()
                serverEnabledPresetIds.clear()
                shellState.onContextChanged(
                    I18n.tr(if (connected) "dlc_manager.server.connect_success" else "dlc_manager.status.disconnected"),
                )
            }
        }
    }

    fun onTabSelected() = shellState.onTabSelected()

    private fun displayStatus(entry: DlcPresetEntry, flow: PresetFlow<DlcPresetEntry>): DlcPresetStatus {
        if (!flow.effectiveEnabled(entry)) return DlcPresetStatus.OFF
        val byId = PresetResolver.byId(serverPresets.toList())
        val identifiers = PresetResolver.resolveEnableIdentifiers(entry.id, byId) { serverItem(it) != null }
        if (identifiers.isEmpty()) return DlcPresetStatus.ON
        for (identifier in identifiers) {
            val item = serverItem(identifier) ?: return DlcPresetStatus.PART
            if (!flow.isPending(entry) && !item.enabled) return DlcPresetStatus.PART
        }
        return DlcPresetStatus.ON
    }

    private fun pendingBlockerNames(
        target: DlcPresetEntry,
        entries: List<DlcPresetEntry>,
        flow: PresetFlow<DlcPresetEntry>,
        lang: String,
    ): List<String> {
        val byId = PresetResolver.byId(entries)
        val targetEnable = PresetResolver.resolveEnableIdentifiers(target.id, byId) { serverItem(it) != null }
        if (targetEnable.isEmpty()) return emptyList()
        val targetConflicts = PresetResolver.resolveConflictIdentifiers(target.id, byId) { serverItem(it) != null }
        return entries
            .filter { it !== target && flow.effectiveEnabled(it) }
            .filter { entry ->
                val enabled = PresetResolver.resolveEnableIdentifiers(entry.id, byId) { serverItem(it) != null }
                val conflicts = PresetResolver.resolveConflictIdentifiers(entry.id, byId) { serverItem(it) != null }
                targetEnable.any { it in conflicts } || targetConflicts.any { it in enabled }
            }
            .mapNotNull { it.resolveDisplayName(lang) }
    }

    private fun serverItem(identifier: String): DlcServerItem? {
        dlcTabProvider()?.let { return it.itemByIdentifier(identifier) }
        return findItemByIdentifier(serverInfoItems(), identifier)
    }

    private fun serverInfoItems(): List<DlcServerItem> =
        store.lastServerInfo.value?.items.orEmpty()

    private fun rememberLoadedPresets(loaded: List<DlcPresetEntry>) {
        serverPresets.clear()
        serverEnabledPresetIds.clear()
        loaded.forEach { entry ->
            val id = entry.id?.takeIf { it.isNotBlank() } ?: return@forEach
            serverPresets.add(entry)
            if (entry.status.isEnabled) serverEnabledPresetIds.add(id)
        }
        applyStatuses(serverPresets, computeStatuses(serverPresets))
    }

    private fun computeStatuses(entries: List<DlcPresetEntry>): Map<String, DlcPresetStatus> {
        val byId = PresetResolver.byId(entries)
        val items = serverInfoItems()
        return buildMap {
            for (entry in entries) {
                val id = entry.id?.takeIf { it.isNotBlank() } ?: continue
                if (id !in serverEnabledPresetIds) {
                    put(id, DlcPresetStatus.OFF)
                    continue
                }
                val identifiers = PresetResolver.resolveEnableIdentifiers(id, byId) {
                    findItemByIdentifier(items, it) != null
                }
                val allEnabled = identifiers.all { identifier ->
                    val item = findItemByIdentifier(items, identifier)
                    item != null && item.enabled
                }
                put(id, if (allEnabled) DlcPresetStatus.ON else DlcPresetStatus.PART)
            }
        }
    }

    private fun applyStatuses(entries: List<DlcPresetEntry>, statuses: Map<String, DlcPresetStatus>) {
        entries.forEach { entry ->
            val id = entry.id?.takeIf { it.isNotBlank() } ?: return@forEach
            entry.setStatus(statuses[id] ?: DlcPresetStatus.OFF)
        }
    }

    private fun findItemByIdentifier(items: List<DlcServerItem>, identifier: String): DlcServerItem? {
        val key = PresetResolver.normalizeIdentifier(identifier)
        if (key.isBlank()) return null
        return items.firstOrNull { item ->
            item.identifier != null && key == PresetResolver.normalizeIdentifier(item.identifier)
        }
    }

    private inner class ServerPresetAdapter : PresetShellState.Adapter<DlcPresetEntry> {
        override fun available() = store.isConnected
        override fun unavailableStatusText() = I18n.tr("dlc_manager.status.disconnected")

        override suspend fun load(): List<DlcPresetEntry> {
            val info = store.withSession { store.fetchList(it) }
            store.rememberServerInfo(info)
            val loaded = info.presets.map { it.toPresetEntry() }
            rememberLoadedPresets(loaded)
            return serverPresets.toList()
        }

        override suspend fun apply(pending: Map<String, Boolean>): PresetShellState.ApplyResult<DlcPresetEntry> {
            pending.forEach { (id, enabled) ->
                if (id.isBlank()) return@forEach
                if (enabled) serverEnabledPresetIds.add(id) else serverEnabledPresetIds.remove(id)
            }
            applyStatuses(serverPresets, computeStatuses(serverPresets))
            return PresetShellState.ApplyResult(
                entries = serverPresets.toList(),
                dlcChanged = pending.isNotEmpty(),
                statusText = I18n.tr("dlc_manager.status.apply_done"),
            )
        }

        override fun id(entry: DlcPresetEntry) = entry.id.orEmpty()
        override fun enabled(entry: DlcPresetEntry) = entry.status.isEnabled
        override fun alarm(entry: DlcPresetEntry) = entry.isAlarm
        override fun displayName(entry: DlcPresetEntry, lang: String) = entry.resolveDisplayName(lang).orEmpty()
        override fun tip(entry: DlcPresetEntry, lang: String) = entry.resolveTip(lang).orEmpty()
        override fun displayStatus(entry: DlcPresetEntry, flow: PresetFlow<DlcPresetEntry>) =
            this@ServerPresetTab.displayStatus(entry, flow)
        override fun blockerNames(
            entry: DlcPresetEntry,
            entries: List<DlcPresetEntry>,
            flow: PresetFlow<DlcPresetEntry>,
            lang: String,
        ) = pendingBlockerNames(entry, entries, flow, lang.ifBlank { DlcPlatformServices.languageCode().ifBlank { "en_us" } })

        override fun afterApplied(result: PresetShellState.ApplyResult<DlcPresetEntry>) {
            val dlcTab = dlcTabProvider() ?: return
            if (!result.dlcChanged) return
            val changed = dlcTab.applyPresetOverrides(result.entries, LinkedHashSet(serverEnabledPresetIds))
            if (changed) {
                modalController.confirm(
                    title = I18n.tr("dlc_manager.preset.title"),
                    message = I18n.tr("dlc_manager.preset.apply_hint"),
                    confirmText = I18n.tr("dlc_manager.preset.goto_dlc"),
                    cancelText = I18n.tr("dlc_manager.preset.goto_later"),
                    richText = false,
                    onConfirm = onGoToServerDlcTab,
                )
            }
        }
    }
}

@Composable
fun ServerPresetTabView(tab: ServerPresetTab) {
    PresetShellView(state = tab.shellState)
}
