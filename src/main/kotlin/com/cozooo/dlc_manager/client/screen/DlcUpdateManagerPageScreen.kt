package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.core.DlcMarkdownRenderer
import com.cozooo.dlc_manager.client.core.DlcMessageAdapter
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.ReleaseApi
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.Action
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.Type
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.UpdateRow
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.normalizeVersion
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.sighs.apricityui.init.Element
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

abstract class DlcUpdateManagerPageScreen(page: DlcUiPage, parent: Screen?) :
    DlcUpdatePageScreen(page, parent, DlcConfirmUtil.buildUpdateManagerTitle()) {
    protected val client: Minecraft get() = Minecraft.getInstance()
    private val scope by lazy { CoroutineScope(SupervisorJob() + client.asCoroutineDispatcher()) }
    private var history: Element? = null
    private var packCheck: Job? = null
    private var dirty = false
    protected var busy = false
        private set

    private fun invalidatePage() { dirty = true }

    final override fun updatePage() {
        if (dirty) {
            dirty = false
            refreshPage()
        }
    }

    override fun shouldCloseOnEsc() = !busy

    override fun removed() {
        packCheck?.cancel()
        packCheck = null
        super.removed()
    }

    protected fun <T> perform(work: suspend () -> T, complete: (Result<T>) -> Unit) {
        if (busy) return
        busy = true
        packCheck?.cancel()
        packCheck = null
        invalidatePage()
        scope.launch {
            val result = try {
                updateIO(work)
            } finally {
                busy = false
                invalidatePage()
            }
            if (client.screen === this@DlcUpdateManagerPageScreen) complete(result)
        }
    }

    protected fun confirm(message: Component, accepted: () -> Unit) {
        client.setScreen(DlcConfirmScreen({ yes ->
            if (yes) accepted() else client.setScreen(this)
        }, title, message, DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()))
    }

    protected fun toast(message: Component) {
        DlcScreenCompat.addOrUpdatePeriodicNotification(DlcScreenCompat.toastManager(client), title, message)
    }

    protected fun footerAction(key: String, enabled: Boolean = true, run: () -> Unit) {
        action(footer, tr(key)) { if (!busy && enabled) run() }.setEnabled(!busy && enabled)
    }

    protected fun packAction(
        repo: String?, url: String?, base: String?, dlc: String?, side: DlcPackReleaseUpdateService.Side,
        entry: DlcServerEntry? = null, api: ReleaseApi = ReleaseApi.local(),
    ) {
        footerAction("dlc_manager.pack_update.check_button", !repo.isNullOrBlank() && packCheck == null) {
            if (packCheck != null) return@footerAction
            invalidatePage()
            packCheck = scope.launch {
                val result = try {
                    DlcPackReleaseUpdateService.checkForUpdates(url, repo, normalizeVersion(base), dlc?.takeUnless { it.isBlank() }, side, api)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                packCheck = null
                invalidatePage()
                if (client.screen !== this@DlcUpdateManagerPageScreen) return@launch
                when {
                    result?.hasUpdate == true -> client.setScreen(DlcModpackUpdateScreen(this@DlcUpdateManagerPageScreen, result, entry))
                    !result?.error.isNullOrBlank() -> toast(DlcMessageAdapter.toCheckFailureComponent(result.error))
                    else -> toast(DlcTextCompat.translatable("dlc_manager.pack_update.no_updates"))
                }
            }
        }
    }

    protected fun renderUpdates(
        list: Element,
        rows: List<UpdateRow>,
        showEmpty: Boolean,
        manageBackups: ((UpdateRow) -> Unit)? = null,
        choose: (UpdateRow) -> Unit,
    ) {
        val scroll = history?.targetScrollTop ?: 0.0
        val panel = node(list, "div", "update-history")
        history = panel
        if (showEmpty && rows.isEmpty()) text(panel, tr("dlc_manager.ui.empty_updates"), "empty-state")
        val lang = DlcPlatformServices.languageCode()
        for (row in rows) {
            val line = node(panel, "div", "update-row")
            val copy = node(line, "div", "update-row-copy")
            text(copy, row.label(), "update-transition")
            if (row.action == Action.REUPDATE) text(copy, tr("dlc_manager.update.rolled_back"), "update-note")
            val changelog = row.meta.resolveChangelog(lang)
            if (changelog.isNotBlank()) {
                val description by lazy(LazyThreadSafetyMode.NONE) { DlcMarkdownRenderer.renderMarkdownComponent(changelog).string }
                tip(line) { DlcUiTooltip.Content(tr("dlc_manager.update.changelog_tooltip_title"), description, emptyList(), "") }
            }
            val controls = node(line, "div", "row-controls")
            if (manageBackups != null && row.type != Type.MANAGER) {
                action(controls, tr("dlc_manager.update.world_manage")) { if (!busy) manageBackups(row) }.setEnabled(!busy)
            }
            val label = when (row.action) {
                Action.NONE -> continue
                Action.REUPDATE -> "dlc_manager.update.reapply"
                Action.UPDATE -> "dlc_manager.update.apply"
                Action.ROLLBACK, Action.MANAGER_ROLLBACK -> "dlc_manager.update.rollback"
            }
            action(controls, tr(label)) { if (!busy) choose(row) }.setEnabled(!busy)
        }
        panel.setScrollTop(scroll)
    }

    private fun UpdateRow.label(): String {
        val baseChanged = normalizeVersion(meta.baseOld) != normalizeVersion(meta.targetBase)
        val dlcChanged = normalizeVersion(meta.dlcOld) != normalizeVersion(meta.targetDlc)
        val prefix = when {
            type == Type.MANAGER -> tr("dlc_manager.update.manager_prefix")
            baseChanged && !dlcChanged && meta.dlcOld.isNullOrBlank() && meta.dlcNew.isNullOrBlank() -> tr("dlc_manager.pack_update.version")
            baseChanged && !dlcChanged -> tr("dlc_manager.update.base_prefix")
            !baseChanged && dlcChanged -> tr("dlc_manager.update.dlc_prefix")
            else -> ""
        }
        return "$prefix$displayOldVersion -> $displayNewVersion"
    }
}
