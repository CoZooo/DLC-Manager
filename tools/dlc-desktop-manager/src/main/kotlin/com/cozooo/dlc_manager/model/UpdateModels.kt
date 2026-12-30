package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner
import com.cozooo.dlc_manager.i18n.I18n

internal fun packCheckFailure(error: String?): String =
    DlcPackReleaseUpdateService.repositoryErrorKey(error)?.let { I18n.tr(it) }
        ?: I18n.tr("dlc_manager.update.remote_check_failed", error)

class UpdateActionFlow(private val actions: Actions) {
    interface Actions {
        fun targetMissing()
        fun managerRollback(targetVersion: String)
        fun rollback(targetVersion: String)
        fun reapply(row: DlcUpdateRowPlanner.UpdateRow)
        fun apply(row: DlcUpdateRowPlanner.UpdateRow)
    }

    fun perform(row: DlcUpdateRowPlanner.UpdateRow?) {
        if (row == null || row.action == DlcUpdateRowPlanner.Action.NONE) return
        when (row.action) {
            DlcUpdateRowPlanner.Action.MANAGER_ROLLBACK -> performRollback(row.rollbackTarget, managerRollback = true)
            DlcUpdateRowPlanner.Action.ROLLBACK -> performRollback(row.rollbackTarget, managerRollback = false)
            DlcUpdateRowPlanner.Action.REUPDATE -> actions.reapply(row)
            DlcUpdateRowPlanner.Action.UPDATE -> actions.apply(row)
            DlcUpdateRowPlanner.Action.NONE -> Unit
        }
    }

    private fun performRollback(targetVersion: String?, managerRollback: Boolean) {
        if (targetVersion.isNullOrBlank()) {
            actions.targetMissing()
            return
        }
        if (managerRollback) actions.managerRollback(targetVersion) else actions.rollback(targetVersion)
    }
}

class UpdateToolbarFlow(private val actions: Actions) {
    fun interface UrlImportPrompt {
        fun submit(url: String?, fileName: String?)
    }

    interface Actions {
        fun enabled(): Boolean
        fun disabled()
        fun refresh()
        fun importPackage()
        fun promptUrlImport(prompt: UrlImportPrompt)
        fun emptyUrl()
        fun importUrl(url: String, fileName: String)
        fun extraAction()
    }

    fun refresh() {
        if (!actions.enabled()) {
            actions.disabled()
            return
        }
        actions.refresh()
    }

    fun importPackage() {
        if (!actions.enabled()) {
            actions.disabled()
            return
        }
        actions.importPackage()
    }

    fun importUrl() {
        if (!actions.enabled()) {
            actions.disabled()
            return
        }
        actions.promptUrlImport(::submitUrl)
    }

    fun extraAction() {
        if (!actions.enabled()) {
            actions.disabled()
            return
        }
        actions.extraAction()
    }

    private fun submitUrl(rawUrl: String?, fileName: String?) {
        val url = rawUrl.orEmpty().trim()
        if (url.isBlank()) {
            actions.emptyUrl()
            return
        }
        actions.importUrl(url, fileName.orEmpty().trim())
    }
}
