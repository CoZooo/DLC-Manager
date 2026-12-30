package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.core.DlcFilePicker
import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerConnection.UpdateResponse
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerUpdateState
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.ReleaseApi
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.Side
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.Action
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.UpdateRow
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.CancellationException
import net.minecraft.client.gui.screens.Screen
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory

class DlcServerUpdateManagerScreen(
    parent: Screen?,
    private val entry: DlcServerEntry?,
) : DlcUpdateManagerPageScreen(DlcUiPage.SERVER_UPDATES, parent) {
    private sealed interface State {
        data object Initial : State
        data object Loading : State
        data object Failed : State
        class Ready(val server: DlcServerUpdateState, val rows: List<UpdateRow>) : State
    }

    private var state: State = State.Initial

    fun refreshData() {
        if (busy) return
        state = State.Loading
        perform({
            val server = DlcServerConnection.fetchUpdateState(entry, 8000) ?: return@perform null
            val rolledBack = DlcUpdateService.isRollbackMarkerActive(server.rollbackFrom, server.baseVersion, server.dlcVersion)
            val plan = DlcUpdateRowPlanner.planServerRows(server.history, server.updates, rolledBack, server.baseVersion, server.dlcVersion)
            val release = if (checkedOnce.compareAndSet(false, true) && !server.updateGitRepo.isNullOrBlank()) {
                try {
                    DlcPackReleaseUpdateService.checkForUpdates(
                        server.modpackUrl, server.updateGitRepo, server.baseVersion, server.dlcVersion, Side.SERVER, server.releaseApi,
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            } else null
            State.Ready(server, plan.rows) to release
        }) { outcome ->
            val data = outcome.getOrNull()
            state = data?.first ?: State.Failed
            val release = data?.second
            if (release?.hasUpdate == true) client.setScreen(DlcModpackUpdateScreen(this, release, entry))
        }
    }

    override fun buildPage() {
        if (state == State.Initial || state == State.Loading && !busy) refreshData()
        val ready = state as? State.Ready
        val server = ready?.server
        val base = server?.baseVersion.orEmpty()
        val dlc = server?.dlcVersion.orEmpty()
        renderUpdates(updateSection(base, dlc), ready?.rows.orEmpty(), ready != null, choose = ::choose)
        footerAction("dlc_manager.update.import", run = ::importUpdate)
        footerAction("dlc_manager.server.update_push", run = ::pushUpdates)
        footerAction("dlc_manager.update.import_url") { client.setScreen(DlcServerUpdateUrlScreen(this, entry)) }
        packAction(
            server?.updateGitRepo?.trim(), server?.modpackUrl?.trim(), base, dlc, Side.SERVER, entry,
            server?.releaseApi ?: ReleaseApi(),
        )
        if (state == State.Failed) action(content, tr("dlc_manager.server.files_refresh")) { refreshData() }.setEnabled(!busy)
        status(when (val current = state) {
            State.Initial, State.Loading -> tr("dlc_manager.server.update_checking")
            State.Failed -> tr("dlc_manager.server.update_failed")
            is State.Ready -> if (current.rows.isEmpty()) tr("dlc_manager.server.update_empty") else ""
        })
    }

    private fun choose(row: UpdateRow) {
        val meta = row.meta
        when (row.action) {
            Action.NONE, Action.MANAGER_ROLLBACK -> Unit
            Action.ROLLBACK -> {
                val target = row.rollbackTarget?.takeUnless { it.isBlank() } ?: return
                confirm(DlcConfirmUtil.buildUpdateConfirmRollbackMessage(target)) {
                    update { DlcServerConnection.rollbackUpdate(entry, 8000, target) }
                }
            }
            Action.UPDATE, Action.REUPDATE -> {
                val message = if (row.action == Action.UPDATE) DlcConfirmUtil.buildUpdateConfirmApplyMessage()
                    else DlcConfirmUtil.buildUpdateConfirmReapplyMessage(meta.baseOld, row.oldVersion, meta.baseNew, row.newVersion)
                confirm(message) {
                    update { DlcServerConnection.applyUpdate(entry, 8000, meta.baseOld, row.oldVersion, meta.baseNew, row.newVersion) }
                }
            }
        }
    }

    private fun update(request: () -> UpdateResponse?) {
        client.setScreen(this)
        perform(request) { result ->
            if (result.getOrNull()?.ok != true) return@perform failed()
            client.setScreen(DlcConfirmScreen({ restart ->
                client.setScreen(this)
                if (restart) perform({ DlcServerConnection.restartServer(entry, 8000) }) { refreshData() }
                else refreshData()
            }, title, DlcTextCompat.translatable("dlc_manager.server.update.restart"),
                DlcTextCompat.translatable("dlc_manager.restart_now"), DlcTextCompat.translatable("dlc_manager.restart_later")))
        }
    }

    private fun failed(key: String = "dlc_manager.server.update_push_failed") {
        client.setScreen(DlcUpdateResultScreen(this, false, DlcTextCompat.translatable(key)))
    }

    private fun importUpdate() {
        val zip = DlcFilePicker.pickAnyFile(tr("dlc_manager.update.import")) ?: return
        perform({ DlcServerConnection.importUpdatePackage(entry, 8000, zip) }) {
            if (it.getOrDefault(false)) refreshData() else failed("dlc_manager.update.failed")
        }
    }

    private fun pushUpdates() {
        val updateDir = DlcConfig.getDlcRoot().resolve("update")
        val gameDir = DlcPaths.gameDir()
        if (!updateDir.isDirectory() || !updateDir.startsWith(gameDir)) return failed()
        val relative = gameDir.relativize(updateDir).invariantSeparatorsPathString
        if (relative.isBlank()) return failed("dlc_manager.update.failed")
        perform({ DlcServerConnection.push(entry, 20000, emptyList(), listOf(relative), "overwrite") }) {
            if (it.getOrDefault(false)) refreshData() else failed()
        }
    }

    companion object {
        private val checkedOnce = AtomicBoolean()
    }
}
