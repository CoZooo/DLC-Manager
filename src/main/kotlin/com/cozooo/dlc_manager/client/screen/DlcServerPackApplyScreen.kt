package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.core.DlcTextFormatter
import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerPackApplyStatus
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

class DlcServerPackApplyScreen(
    private val manager: DlcServerPackManagerScreen,
    private val entry: DlcServerEntry,
    private val order: List<String>,
    private val uninstallIdentifiers: List<String>,
    private val installArchives: List<String>,
) : DlcPageScreen(DlcUiPage.SERVER_PACK_APPLY, manager, DlcTextCompat.translatable("dlc_manager.server.pack.manager_title")) {
    private enum class Command { PAUSE, RESUME, CANCEL }

    private val scope by lazy { serverPageScope() }
    private val command = MutableStateFlow<Command?>(null)
    private var monitor: Job? = null
    private var started = false
    private var finished = false
    private var canceling = false
    private var status: DlcServerPackApplyStatus? = null
    private var statusText = ""
    private var statusDetail: String? = null
    private lateinit var pauseButton: DlcUiButton
    private lateinit var cancelButton: DlcUiButton

    private fun monitorApply() {
        if (finished || monitor != null) return
        val start = !started
        started = true
        monitor = scope.launch {
            if (start) {
                val initial = serverRequest {
                    DlcServerConnection.startPackApply(entry, TIMEOUT_MS, order, uninstallIdentifiers, installArchives)
                } ?: return@launch finish(false, "start failed")
                accept(initial)
            }
            while (!finished) {
                val action = withTimeoutOrNull(250L) { command.filterNotNull().first() }
                val next = serverRequest {
                    when (action) {
                        Command.PAUSE -> DlcServerConnection.pausePackApply(entry, TIMEOUT_MS)
                        Command.RESUME -> DlcServerConnection.resumePackApply(entry, TIMEOUT_MS)
                        Command.CANCEL -> DlcServerConnection.cancelPackApply(entry, TIMEOUT_MS)
                        null -> DlcServerConnection.fetchPackApplyStatus(entry, STATUS_TIMEOUT_MS)
                    }
                }
                if (action == Command.CANCEL && next != null) canceling = true
                if (action != null) command.compareAndSet(action, null)
                if (next != null) accept(next) else if (action != null) updateControls()
            }
        }
    }

    private fun accept(next: DlcServerPackApplyStatus) {
        status = next
        statusText = formatRemoteStatus(next.message).string
        statusDetail = operationDetailFor(next.detail)?.string
        if (next.finished) finish(next.success, next.error ?: next.message) else updateControls()
    }

    private fun submit(action: Command) {
        if (finished || canceling || command.value == Command.CANCEL) return
        if (action != Command.CANCEL && (status == null || command.value != null)) return
        command.value = action
        updateControls()
    }

    private fun finish(success: Boolean, message: String?) {
        finished = true
        val client = Minecraft.getInstance()
        if (client.screen !== this) return
        manager.finishServerPackApply(success, message)
        if (success) manager.showServerRestartPrompt() else client.setScreen(manager)
    }

    private fun updateControls() {
        val pending = command.value
        val stopping = canceling || pending == Command.CANCEL
        val key = when {
            pending == Command.PAUSE -> "dlc_manager.pack.pausing"
            status?.paused == true -> "dlc_manager.pack.continue_install"
            else -> "dlc_manager.pack.pause_install"
        }
        pauseButton.setDisplayString(tr(key))
        pauseButton.setEnabled(!finished && !stopping && pending == null && status != null)
        cancelButton.setDisplayString(tr(if (stopping) "dlc_manager.pack.canceling" else "dlc_manager.pack.cancel_install"))
        cancelButton.setEnabled(!finished && !stopping)
    }

    private fun formatRemoteStatus(message: String?): Component {
        if (message.isNullOrBlank()) {
            return DlcTextCompat.translatable("dlc_manager.pack.applying")
        }
        return if (message.startsWith("dlc_manager.")) {
            DlcTextCompat.translatable(message)
        } else {
            DlcTextFormatter.parse(message)
        }
    }

    private fun operationDetailFor(raw: String?): Component? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value == "dlc_manager.pack.selecting_source") return null
        return when {
            value.startsWith("Downloading ") -> DlcTextCompat.translatable("dlc_manager.pack.downloading_file", value.removePrefix("Downloading "))
            value.startsWith("Resolved ") -> DlcTextCompat.translatable("dlc_manager.pack.resolved_file", value.removePrefix("Resolved "))
            value.startsWith("Installing ") -> DlcTextCompat.translatable("dlc_manager.pack.installing", value.removePrefix("Installing "))
            value.startsWith("Uninstalling installed DLC items") -> DlcTextCompat.translatable("dlc_manager.pack.operation_uninstalling")
            value.startsWith("Uninstalling ") -> DlcTextCompat.translatable("dlc_manager.pack.uninstalling", value.removePrefix("Uninstalling "))
            value.startsWith("Restoring ") -> DlcTextCompat.translatable("dlc_manager.pack.restoring_file", value.removePrefix("Restoring "))
            value.startsWith("Preparing ") -> DlcTextCompat.translatable("dlc_manager.pack.preparing_pack", value.removePrefix("Preparing "))
            value.startsWith("Backing up ") -> DlcTextCompat.translatable("dlc_manager.pack.backing_up_pack", value.removePrefix("Backing up "))
            value == "Applying runtime changes" -> DlcTextCompat.translatable("dlc_manager.pack.applying_runtime")
            value == "Writing metadata" -> DlcTextCompat.translatable("dlc_manager.pack.writing_metadata")
            value.startsWith("Installed ") -> DlcTextCompat.translatable("dlc_manager.pack.installed_pack", value.removePrefix("Installed "))
            value.startsWith("Uninstalled ") -> DlcTextCompat.translatable("dlc_manager.pack.uninstalled_pack", value.removePrefix("Uninstalled "))
            value.startsWith("dlc_manager.") -> DlcTextCompat.translatable(value)
            else -> DlcTextFormatter.parse(value)
        }
    }

    override fun shouldCloseOnEsc() = finished

    override fun removed() {
        monitor?.cancel()
        monitor = null
        super.removed()
    }

    override fun buildPage() {
        val body = node(content, "div", "page-dialog")
        live(body, {
            when {
                canceling || command.value == Command.CANCEL -> tr("dlc_manager.pack.canceling")
                command.value == Command.PAUSE -> tr("dlc_manager.pack.pausing")
                command.value == Command.RESUME || status == null -> tr("dlc_manager.pack.applying")
                else -> statusText
            }
        }, "section-title")
        progress(body) { status?.progress?.toDouble() ?: -1.0 }
        live(body, {
            status?.progress?.takeIf { it >= 0 }?.let { "${(it.coerceAtMost(1f) * 100).roundToInt()}%" }.orEmpty()
        }, "page-description")
        live(body, { statusDetail }, "page-message")
        cancelButton = action(footer, tr("dlc_manager.pack.cancel_install")) { submit(Command.CANCEL) }
        cancelButton.getElement().setAttribute("class", "button danger")
        pauseButton = action(footer, tr("dlc_manager.pack.pause_install")) {
            submit(if (status?.paused == true) Command.RESUME else Command.PAUSE)
        }
        pauseButton.getElement().setAttribute("class", "button primary")
        updateControls()
        monitorApply()
    }

    companion object {
        private const val TIMEOUT_MS = 8000
        private const val STATUS_TIMEOUT_MS = 3000
    }
}
