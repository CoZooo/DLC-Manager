package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.core.DlcFilePicker
import com.cozooo.dlc_manager.client.core.DlcMessageAdapter
import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.Side
import com.cozooo.dlc_manager.client.update.DlcUpdateMeta
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.Action
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.UpdateRow
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.normalizeVersion
import com.cozooo.dlc_manager.client.update.DlcUpdateRuntime
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService.PackageImport
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateCheckResult
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateRollbackResult
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import net.minecraft.client.gui.screens.Screen

class DlcUpdateManagerScreen(parent: Screen?) : DlcUpdateManagerPageScreen(DlcUiPage.LOCAL_UPDATES, parent) {
    private class Overview(val snapshot: DlcUpdateRuntime.ClientUpdateSnapshot, val plan: DlcUpdateRowPlanner.PlanResult)

    private var overview: Overview? = null
    private var loadFailed = false
    private val statusText = MutableStateFlow<String?>(null)

    fun refreshData() {
        if (busy) return
        overview = null
        loadFailed = false
        perform({
            val snapshot = DlcUpdateRuntime.loadClientSnapshot(DlcPaths.dlcRoot())
            val plan = DlcUpdateRowPlanner.planClientRows(
                snapshot.history, DlcSelfUpdateService.loadHistory(), snapshot.updateCheck,
                snapshot.rolledBackMode, snapshot.baseVersion, snapshot.currentVersion,
            )
            Overview(snapshot, plan)
        }) { result ->
            overview = result.getOrNull()
            loadFailed = result.isFailure
        }
    }

    override fun buildPage() {
        val data = overview
        if (data == null) {
            if (loadFailed) {
                action(content, tr("dlc_manager.server.files_refresh")) { refreshData() }
                status(tr("dlc_manager.server.update_failed"))
            } else {
                if (!busy) refreshData()
                status(tr("dlc_manager.server.update_checking"))
            }
            return
        }
        status("")
        val snapshot = data.snapshot
        val plan = data.plan
        val base = snapshot.baseVersion
        val dlc = snapshot.currentVersion
        if (busy && statusText.value != null) {
            renderExecution({ DlcMessageAdapter.toProgressText(statusText.value) }, normalizeVersion(base), normalizeVersion(dlc))
            return
        }
        val list = updateSection(base, dlc)
        if (snapshot.rolledBackMode) {
            val current = "${normalizeVersion(base)}+${normalizeVersion(dlc)}"
            text(list, tr("dlc_manager.update.rollback_info", snapshot.rollbackFrom.orEmpty(), current), "page-warning")
        }
        if (plan.hasVisibleUpdates) text(list, tr("dlc_manager.update.desc"), "page-description")
        renderUpdates(list, plan.rows, true, ::manageBackups, ::choose)
        footerAction("dlc_manager.update.import", run = ::importUpdate)
        footerAction("dlc_manager.update.import_url") { client.setScreen(DlcUpdateUrlScreen(this)) }
        packAction(DlcConfig.getUpdateManifestUrl(), DlcConfig.getModpackUrl(), base, dlc, Side.CLIENT)
    }

    override fun showHeaderBackButton() = !busy || statusText.value == null

    private fun manageBackups(row: UpdateRow) {
        val meta = row.meta
        val root = DlcUpdateService.resolveMetaRootByPair(DlcPaths.dlcRoot(), meta.targetBase, meta.targetDlc)
            ?: return toast(DlcTextCompat.translatable("dlc_manager.update.dlc_root_missing"))
        client.setScreen(DlcWorldBackupScreen(this, root))
    }

    private fun choose(row: UpdateRow) {
        val meta = row.meta
        when (row.action) {
            Action.NONE -> Unit
            Action.ROLLBACK, Action.MANAGER_ROLLBACK -> {
                val target = row.rollbackTarget?.takeUnless { it.isBlank() } ?: return
                confirm(DlcConfirmUtil.buildUpdateConfirmRollbackMessage(target)) {
                    rollback(target, row.action == Action.MANAGER_ROLLBACK)
                }
            }
            Action.UPDATE -> confirm(DlcConfirmUtil.buildUpdateConfirmApplyMessage()) { prepare(meta) }
            Action.REUPDATE -> {
                val language = DlcPlatformServices.languageCode()
                perform({ DlcUpdateService.buildChangelogText(meta.resolveChain(), language) }) { preview ->
                    if (preview.isFailure) return@perform failed()
                    confirm(DlcConfirmUtil.buildUpdateConfirmReapplyMessage(
                        meta.baseOld, meta.dlcOld, meta.baseNew, meta.dlcNew, preview.getOrNull(),
                    )) { prepare(meta) }
                }
            }
        }
    }

    private fun rollback(target: String, manager: Boolean) {
        statusText.value = "dlc_manager.update.rolling_back"
        client.setScreen(this)
        perform({
            if (manager) {
                if (DlcSelfUpdateService.rollbackToPrevious()) UpdateRollbackResult.success(target)
                else UpdateRollbackResult.failed(null)
            } else DlcUpdateService.rollbackTo(target)
        }) { outcome ->
            statusText.value = null
            val result = outcome.getOrNull()
            val success = result?.isSuccess == true
            val message = when {
                success -> DlcTextCompat.translatable("dlc_manager.update.rollback_success")
                manager || result == null -> DlcTextCompat.translatable("dlc_manager.update.rollback_failed")
                else -> DlcTextCompat.translatable("dlc_manager.update.rollback_failed_detail", result.message)
            }
            client.setScreen(DlcUpdateResultScreen(this, success, message))
        }
    }

    private fun DlcUpdateMeta.resolveChain() =
        DlcUpdateService.resolveUpdateChainTo(baseOld, dlcOld, baseNew, dlcNew, true)

    private fun prepare(meta: DlcUpdateMeta) {
        client.setScreen(this)
        perform({ meta.resolveChain() }) { result ->
            val chain = result.getOrNull()
            if (chain.isNullOrEmpty()) return@perform failed()
            DlcUpdatePackGuard.confirmBeforeUpdate(this, chain) { check, uninstall ->
                statusText.value = "dlc_manager.update.applying"
                perform({
                    applyClientUpdates(chain, check, uninstall) { status, _ -> statusText.value = status.orEmpty() }
                }) { outcome ->
                    statusText.value = null
                    client.setScreen(outcome.resultScreen(this))
                }
            }
        }
    }

    private fun failed() {
        client.setScreen(DlcUpdateResultScreen(this, false, DlcTextCompat.translatable("dlc_manager.update.failed")))
    }

    private fun importUpdate() {
        val picked = DlcFilePicker.pickUpdateZip("Import Update") ?: return
        perform({
            val result = DlcUpdateService.importLocalPackage(picked)
            result to if (result == PackageImport.Imported) DlcUpdateService.checkForUpdates(true) else null
        }) { outcome ->
            val (result, check) = outcome.getOrElse { return@perform failed() }
            when (result) {
                PackageImport.Imported -> promptImportedUpdate(check ?: return@perform failed())
                PackageImport.Rejected -> toast(DlcTextCompat.translatable("dlc_manager.update.dlc_root_missing"))
                is PackageImport.Invalid -> toast(DlcMessageAdapter.toImportValidationComponent(result.validation))
            }
        }
    }

    private fun promptImportedUpdate(check: UpdateCheckResult) {
        if (check.hasUpdates()) {
            client.setScreen(DlcUpdatePromptScreen(this, check))
        } else {
            toast(DlcTextCompat.translatable("dlc_manager.update.no_updates"))
            refreshData()
        }
    }
}
