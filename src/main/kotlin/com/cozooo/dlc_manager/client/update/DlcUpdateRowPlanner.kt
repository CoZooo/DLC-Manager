package com.cozooo.dlc_manager.client.update

import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService
import com.cozooo.dlc_manager.client.server.DlcServerUpdateInfo

object DlcUpdateRowPlanner {
    enum class Action {
        NONE,
        ROLLBACK,
        REUPDATE,
        UPDATE,
        MANAGER_ROLLBACK
    }

    enum class Type {
        UPDATE,
        MANAGER
    }

    class UpdateRow(
        @JvmField val meta: DlcUpdateMeta,
        @JvmField val action: Action,
        @JvmField val type: Type,
        @JvmField val oldVersion: String?,
        @JvmField val newVersion: String?,
        @JvmField val rollbackTarget: String?,
        @JvmField val displayOldVersion: String?,
        @JvmField val displayNewVersion: String?,
    )

    class PlanResult(
        @JvmField val rows: List<UpdateRow>,
        @JvmField val hasVisibleUpdates: Boolean,
    )

    @JvmStatic
    fun planClientRows(
        history: List<DlcUpdateMeta>?,
        selfHistory: DlcSelfUpdateService.SelfUpdateHistory?,
        updateCheck: DlcUpdateService.UpdateCheckResult?,
        rolledBackMode: Boolean,
        currentBaseVersion: String?,
        currentVersion: String?,
    ): PlanResult = plan(history, rolledBackMode, currentBaseVersion, currentVersion, selfHistory) {
        if (updateCheck == null || !updateCheck.hasUpdates()) return@plan
        for (pkg in updateCheck.updates) {
            val manifest = pkg?.manifest ?: continue
            val version = manifest.version ?: continue
            if (!manifest.isHidden) {
                addUpdate(version.base, version.dlcOld, version.baseNew, version.dlcNew, manifest.changelog)
            }
        }
    }

    @JvmStatic
    fun planServerRows(
        history: List<DlcUpdateMeta?>?,
        updates: List<DlcServerUpdateInfo?>?,
        rolledBackMode: Boolean,
        currentBaseVersion: String?,
        currentVersion: String?,
    ): PlanResult = plan(history, rolledBackMode, currentBaseVersion, currentVersion) {
        for (info in updates.orEmpty()) {
            if (info == null || info.hidden) continue
            addUpdate(info.baseOld, info.dlcOld, info.baseNew, info.dlcNew, info.changelog)
        }
    }

    private inline fun plan(
        history: List<DlcUpdateMeta?>?,
        rolledBack: Boolean,
        currentBase: String?,
        currentDlc: String?,
        manager: DlcSelfUpdateService.SelfUpdateHistory? = null,
        updates: MutableList<UpdateRow>.() -> Unit,
    ): PlanResult {
        val rows = mutableListOf<UpdateRow>()
        val old = manager?.oldVersion
        val new = manager?.newVersion
        if (!old.isNullOrBlank() && !new.isNullOrBlank()) {
            val meta = DlcUpdateMeta().apply { dlcOld = old; dlcNew = new }
            rows += UpdateRow(meta, Action.MANAGER_ROLLBACK, Type.MANAGER, old, new, old, old, new)
        }
        for (meta in history.orEmpty()) {
            if (meta == null || meta.hidden) continue
            val future = rolledBack && compareState(meta.targetBase, meta.targetDlc, currentBase, currentDlc) > 0
            rows += meta.row(if (future) Action.REUPDATE else Action.ROLLBACK)
        }
        val historySize = rows.size
        if (!rolledBack) rows.updates()
        return PlanResult(rows, rows.size > historySize)
    }

    private fun MutableList<UpdateRow>.addUpdate(
        oldBase: String?, oldDlc: String?, newBase: String?, newDlc: String?, log: Map<String, String>?,
    ) {
        val meta = DlcUpdateMeta().apply {
            baseOld = oldBase
            baseNew = newBase?.takeUnless { it.isBlank() }
            dlcOld = oldDlc
            dlcNew = newDlc
            setChangelog(log)
        }
        add(meta.row(Action.UPDATE))
    }

    private fun DlcUpdateMeta.row(action: Action): UpdateRow {
        val oldBase = normalizeVersion(baseOld)
        val newBase = normalizeVersion(targetBase)
        val oldDlc = normalizeVersion(dlcOld)
        val newDlc = normalizeVersion(targetDlc)
        val rollback = "$oldBase+$oldDlc"
        val (from, to) = when {
            oldBase != newBase && oldDlc == newDlc -> oldBase to newBase
            oldBase == newBase && oldDlc != newDlc -> oldDlc to newDlc
            else -> rollback to "$newBase+$newDlc"
        }
        return UpdateRow(this, action, Type.UPDATE, dlcOld, dlcNew, rollback, from, to)
    }

    @JvmStatic
    fun visibleOnly(input: List<DlcUpdateMeta?>?): List<DlcUpdateMeta> =
        input.orEmpty().mapNotNull { it?.takeUnless { meta -> meta.hidden } }

    private fun compareState(leftBase: String?, leftDlc: String?, rightBase: String?, rightDlc: String?): Int {
        val baseCompare = DlcUpdateService.compareVersions(normalizeVersion(leftBase), normalizeVersion(rightBase))
        if (baseCompare != 0) {
            return baseCompare
        }
        return DlcUpdateService.compareVersions(normalizeVersion(leftDlc), normalizeVersion(rightDlc))
    }

    internal fun normalizeVersion(value: String?) = value?.trim().orEmpty().ifBlank { "1.0.0" }
}
