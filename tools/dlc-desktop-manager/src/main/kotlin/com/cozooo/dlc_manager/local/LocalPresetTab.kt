package com.cozooo.dlc_manager.local

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import com.cozooo.dlc_manager.client.preset.DlcPresetEntry
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.client.preset.DlcPresetStatus
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.model.PresetFlow
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.shells.PresetShellState
import com.cozooo.dlc_manager.ui.shells.PresetShellView
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.coroutines.CoroutineScope

@Stable
class LocalPresetTab(
    scope: CoroutineScope,
    private val modalController: ModalController,
    private val capturePresetSnapshot: () -> Unit,
    private val snapshotDlcState: () -> Map<String, Boolean>,
    private val syncPresetDlcChanges: (Map<String, Boolean>) -> Boolean,
    private val onGoToLocalDlcTab: () -> Unit,
) {
    private var gameDirSelected = false

    val shellState: PresetShellState<DlcPresetEntry> = PresetShellState(
        scope = scope,
        modalController = modalController,
        adapter = LocalPresetAdapter(),
    )

    fun onGameDirChanged() {
        gameDirSelected = true
        shellState.onContextChanged(I18n.tr("dlc_manager.local.game_dir_changed"))
        shellState.refreshAsync()
    }

    fun onTabSelected() = shellState.onTabSelected()
    fun hasPendingChanges(): Boolean = shellState.hasPendingChanges()
    fun applyPendingChanges() = shellState.applyPendingChanges()
    fun cancelPendingChanges() = shellState.cancelPendingChanges()

    private fun displayStatus(item: DlcPresetEntry, flow: PresetFlow<DlcPresetEntry>): DlcPresetStatus {
        if (!flow.isPending(item)) {
            if (!item.status.isEnabled) return DlcPresetStatus.OFF
            return statusFromCurrentDlcState(item)
        }
        if (!flow.effectiveEnabled(item)) return DlcPresetStatus.OFF
        return statusFromPendingEnable(item)
    }

    private fun statusFromCurrentDlcState(item: DlcPresetEntry): DlcPresetStatus {
        val identifiers = DlcPresetRuntimeState.resolveEffectiveEnableIdentifiers(item.id)
        if (identifiers.isEmpty()) return DlcPresetStatus.ON
        val allEnabled = identifiers.all { identifier ->
            val dlc = DlcRuntimeState.getItemByIdentifier(identifier)
            dlc != null && effectiveDlcEnabled(dlc)
        }
        return if (allEnabled) DlcPresetStatus.ON else DlcPresetStatus.PART
    }

    private fun statusFromPendingEnable(item: DlcPresetEntry): DlcPresetStatus {
        val identifiers = DlcPresetRuntimeState.resolveEffectiveEnableIdentifiers(item.id)
        if (identifiers.isEmpty()) return DlcPresetStatus.ON
        return if (identifiers.all { DlcRuntimeState.getItemByIdentifier(it) != null }) {
            DlcPresetStatus.ON
        } else {
            DlcPresetStatus.PART
        }
    }

    private fun effectiveDlcEnabled(item: DlcItem): Boolean =
        DlcRuntimeState.getOverride(item.getId()) ?: item.isEnabled()

    private fun pendingBlockerNames(
        target: DlcPresetEntry,
        entries: List<DlcPresetEntry>,
        flow: PresetFlow<DlcPresetEntry>,
        lang: String,
    ): List<String> {
        val targetEnable = DlcPresetRuntimeState.resolveEffectiveEnableIdentifiers(target.id)
        if (targetEnable.isEmpty()) return emptyList()
        val targetConflicts = DlcPresetRuntimeState.resolveEffectiveConflictIdentifiers(target.id)
        val blockers = entries
            .filter { it !== target && flow.effectiveEnabled(it) }
            .filter { entry ->
                val enabled = DlcPresetRuntimeState.resolveEffectiveEnableIdentifiers(entry.id)
                val conflicts = DlcPresetRuntimeState.resolveEffectiveConflictIdentifiers(entry.id)
                targetEnable.any { it in conflicts } || targetConflicts.any { it in enabled }
            }
            .mapNotNull { it.resolveDisplayName(lang) }
            .toMutableList()
        if (blockers.isEmpty() && DlcPresetRuntimeState.isPresetBlocked(target.id)) {
            blockers.addAll(DlcPresetRuntimeState.getPresetBlockerNames(target.id, lang))
        }
        return blockers
    }

    private inner class LocalPresetAdapter : PresetShellState.Adapter<DlcPresetEntry> {
        override fun available() = gameDirSelected
        override fun unavailableStatusText() = I18n.tr("dlc_manager.status.select_game_dir")

        override suspend fun load(): List<DlcPresetEntry> {
            val loaded = DlcPresetRuntimeState.getPresets()
            if (loaded.isNotEmpty()) return loaded
            DlcPresetRuntimeState.reload()
            return DlcPresetRuntimeState.getPresets()
        }

        override suspend fun apply(pending: Map<String, Boolean>): PresetShellState.ApplyResult<DlcPresetEntry> {
            capturePresetSnapshot()
            val before = snapshotDlcState()
            pending.forEach { (id, enabled) -> DlcPresetRuntimeState.setPresetEnabled(id, enabled) }
            DlcPresetRuntimeState.applyOverridesToRuntime()
            DlcPresetRuntimeState.syncStatusFromRuntime()
            val dlcChanged = syncPresetDlcChanges(before)
            return PresetShellState.ApplyResult(
                entries = DlcPresetRuntimeState.getPresets(),
                dlcChanged = dlcChanged,
                statusText = I18n.tr("dlc_manager.status.apply_done"),
            )
        }

        override fun id(entry: DlcPresetEntry) = entry.id.orEmpty()
        override fun enabled(entry: DlcPresetEntry) = entry.status.isEnabled
        override fun alarm(entry: DlcPresetEntry) = entry.isAlarm
        override fun displayName(entry: DlcPresetEntry, lang: String) = entry.resolveDisplayName(lang).orEmpty()
        override fun tip(entry: DlcPresetEntry, lang: String) = entry.resolveTip(lang).orEmpty()
        override fun displayStatus(entry: DlcPresetEntry, flow: PresetFlow<DlcPresetEntry>) =
            this@LocalPresetTab.displayStatus(entry, flow)
        override fun blockerNames(entry: DlcPresetEntry, entries: List<DlcPresetEntry>, flow: PresetFlow<DlcPresetEntry>, lang: String) =
            pendingBlockerNames(entry, entries, flow, lang.ifBlank { DlcPlatformServices.languageCode() })

        override fun afterApplied(result: PresetShellState.ApplyResult<DlcPresetEntry>) {
            if (result.dlcChanged) {
                modalController.confirm(
                    title = I18n.tr("dlc_manager.preset.title"),
                    message = I18n.tr("dlc_manager.preset.apply_hint"),
                    confirmText = I18n.tr("dlc_manager.preset.goto_dlc"),
                    cancelText = I18n.tr("dlc_manager.preset.goto_later"),
                    richText = false,
                    onConfirm = onGoToLocalDlcTab,
                )
            }
        }
    }
}

@Composable
fun LocalPresetTabView(tab: LocalPresetTab) {
    PresetShellView(state = tab.shellState)
}
