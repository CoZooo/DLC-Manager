package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.DlcClientRuntime
import com.cozooo.dlc_manager.client.core.DlcMessageAdapter
import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.CheckResult
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.DownloadResult
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.ReleaseStep
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.Side
import com.cozooo.dlc_manager.client.update.DlcUpdateClient
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcModpackUpdateScreen(
    parent: Screen?,
    private val checkResult: CheckResult,
    private val serverEntry: DlcServerEntry? = null,
    private val allowSkipThisUpdate: Boolean = false,
) : DlcPageScreen(
    if (serverEntry == null) DlcUiPage.LOCAL_MODPACK_UPDATE else DlcUiPage.SERVER_MODPACK_UPDATE,
    parent, DlcTextCompat.translatable("dlc_manager.pack_update.title"),
) {
    private sealed interface State {
        class Ready(val error: String? = null, val message: String? = null) : State
        data class Downloading(
            val message: String,
            val progress: Float = 0f,
            val step: Int = -1,
            val file: String? = null,
            val cancel: Boolean = false,
        ) : State
    }

    private val state = MutableStateFlow<State>(State.Ready())
    private val downloading get() = state.value as? State.Downloading
    private var syncButtons: () -> Unit = {}

    override fun shouldCloseOnEsc() = downloading == null

    private fun normalizeVersion(value: String?) = value?.takeIf(String::isNotBlank) ?: "1.0.0"

    private fun formatVersionLineValue(current: String?, target: String?): String {
        val from = normalizeVersion(current)
        val to = normalizeVersion(target)
        return if (from == to) from else "$from → $to"
    }

    private fun formatTransition(step: ReleaseStep): String {
        val from = normalizeVersion(step.oldBase)
        val to = normalizeVersion(step.newBase)
        if (!checkResult.currentDlcPresent) return "$from → $to"
        val oldDlc = step.oldDlc?.takeIf(String::isNotBlank) ?: checkResult.currentDlc
        val newDlc = step.newDlc?.takeIf(String::isNotBlank) ?: oldDlc
        return "$from+${normalizeVersion(oldDlc)} → $to+${normalizeVersion(newDlc)}"
    }

    private fun onDownloadButton() {
        if (downloading != null) {
            state.update { if (it is State.Downloading) it.copy(cancel = true) else it }
            return
        }
        if (!checkResult.canDownload) return
        state.value = State.Downloading(tr("dlc_manager.pack_update.downloading"))
        syncButtons()
        DlcClientRuntime.clientTasks.launch {
            val result = updateIO {
                DlcPackReleaseUpdateService.downloadPackages(
                    checkResult, if (serverEntry == null) Side.CLIENT else Side.SERVER,
                    progress = ::reportProgress,
                    canceled = { downloading?.cancel == true },
                    importRemote = serverEntry?.let { entry ->
                        { url, name -> DlcServerConnection.importUpdatePackageFromUrl(entry, 600000, url, name) }
                    },
                )
            }.getOrElse { return@launch fail(it.message) }
            when (result) {
                DownloadResult.Canceled -> state.value = State.Ready(tr("dlc_manager.pack_update.canceled"))
                is DownloadResult.Failed -> fail(result.message)
                DownloadResult.Success -> if (serverEntry != null) {
                    state.value = State.Ready()
                    (pageParent as? DlcServerUpdateManagerScreen)?.refreshData()
                    onClose()
                } else {
                    val check = updateIO { DlcUpdateService.checkForUpdates(true) }.getOrElse { return@launch fail(it.message) }
                    state.value = State.Ready()
                    if (check.hasUpdates()) {
                        DlcUpdateClient.showPrompt(pageParent, check)
                    } else {
                        DlcScreenCompat.addOrUpdatePeriodicNotification(
                            DlcScreenCompat.toastManager(Minecraft.getInstance()),
                            DlcTextCompat.translatable("dlc_manager.update.manager_title"),
                            DlcTextCompat.translatable("dlc_manager.pack_update.download_success"),
                        )
                        onClose()
                    }
                }
            }
        }
    }

    private fun reportProgress(index: Int, count: Int, file: String, overall: Float) {
        state.update { current ->
            if (current !is State.Downloading) return@update current
            if (current.step == index && current.file == file) current.copy(progress = overall)
            else current.copy(
                message = tr("dlc_manager.pack_update.downloading_file", index + 1, count, file.ifBlank { "package.zip" }),
                step = index, file = file, progress = overall,
            )
        }
    }

    private fun fail(reason: String?) {
        val error = DlcMessageAdapter.toDownloadFailureComponent(reason?.takeIf(String::isNotBlank) ?: "failed")
        state.value = State.Ready(error.string, downloading?.message)
    }

    override fun buildPage() {
        content.parentElement.setAttribute("class", "page-shell update-page")

        val steps = checkResult.fullSteps.takeIf { it.isNotEmpty() } ?: checkResult.steps
        val baseChanged = normalizeVersion(checkResult.currentBase) != normalizeVersion(checkResult.targetBase)
        val hasLegacyDlc = checkResult.currentDlcPresent
        val dlcChanged = hasLegacyDlc && normalizeVersion(checkResult.currentDlc) != normalizeVersion(checkResult.targetDlc)
        if (baseChanged || dlcChanged) {
            val versions = node(content, "div", "update-version-lines")
            if (!hasLegacyDlc) {
                val line = node(versions, "div", "update-version-line")
                text(line, tr("dlc_manager.pack_update.version"), "update-version-label")
                text(line, formatVersionLineValue(checkResult.currentBase, checkResult.targetBase), "update-version-value")
            } else if (baseChanged) {
                val line = node(versions, "div", "update-version-line")
                text(line, tr("dlc_manager.pack_update.base"), "update-version-label")
                text(line, formatVersionLineValue(checkResult.currentBase, checkResult.targetBase), "update-version-value")
            }
            if (dlcChanged) {
                val line = node(versions, "div", "update-version-line")
                text(line, tr("dlc_manager.pack_update.dlc"), "update-version-label")
                text(line, formatVersionLineValue(checkResult.currentDlc, checkResult.targetDlc), "update-version-value")
            }
        }
        if (checkResult.hasLatestGap) text(content, tr("dlc_manager.pack_update.latest_unreachable_no_download"), "page-warning")
        if (steps.isNotEmpty()) text(content, tr("dlc_manager.update.changelog_tooltip_title"), "update-changelog-title")
        for (step in steps) {
            val part = section(formatTransition(step), null)
            markdown(part, step.changelog)
        }
        val downloadStatus = node(footer, "div", "update-download-status")
        live(downloadStatus, { downloading?.message ?: (state.value as? State.Ready)?.message }, "page-description")
        live(downloadStatus, { (state.value as? State.Ready)?.error }, "page-error")
        showWhen(downloadStatus) { downloading != null || (state.value as? State.Ready)?.error != null }
        val meter = progress(downloadStatus) { downloading?.progress?.toDouble() ?: 0.0 }
        showWhen(meter) { downloading != null }

        val skip = action(footer, tr("dlc_manager.pack_update.skip"), ::onClose)
        val skipVersion = if (allowSkipThisUpdate && serverEntry == null) {
            action(footer, tr("dlc_manager.self_update.skip_this_update")) {
                DlcPackReleaseUpdateService.skipPromptForUpdate(checkResult, Side.CLIENT)
                onClose()
            }
        } else null
        val url = checkResult.modpackUrl
        val open = action(footer, tr("dlc_manager.pack_update.open_modpack")) { DlcScreenCompat.openUri(url) }
        val label = tr(if (checkResult.hasLatestGap) "dlc_manager.pack_update.download_reachable" else "dlc_manager.pack_update.download")
        val cancel = tr("dlc_manager.pack_update.cancel_download")
        val download = action(footer, label, ::onDownloadButton)
        download.getElement().setAttribute("class", "button primary")
        val available = checkResult.canDownload
        syncButtons = {
            val idle = downloading == null
            skip.setEnabled(idle)
            skipVersion?.setEnabled(idle)
            open.setEnabled(idle && url.isNotBlank())
            download.setEnabled(!idle || available)
            download.setDisplayString(if (idle) label else cancel)
        }
        syncButtons()
    }

    override fun updatePage() = syncButtons()
}
