package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.sighs.apricityui.init.Element
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import kotlin.math.roundToInt

abstract class DlcUrlPageScreen<T>(
    page: DlcUiPage,
    parent: Screen?,
    private val prefix: String,
    private val canCancel: Boolean = false,
    private val showProgress: Boolean = true,
) : DlcPageScreen(page, parent, DlcTextCompat.translatable("$prefix.import_url_title")) {
    private sealed interface Transfer {
        object Idle : Transfer
        data class Downloading(val fraction: Float = 0f) : Transfer
        data class Canceling(val fraction: Float) : Transfer
        data class Failed(val message: String) : Transfer
    }

    private val clientScope by lazy { CoroutineScope(Minecraft.getInstance().asCoroutineDispatcher()) }
    private var request: Job? = null
    private val transfer = MutableStateFlow<Transfer>(Transfer.Idle)
    private var frame: Transfer = Transfer.Idle
    private var url = ""
    private lateinit var field: Element
    private lateinit var paste: DlcUiButton
    private lateinit var download: DlcUiButton
    private val Transfer.busy get() = this is Transfer.Downloading || this is Transfer.Canceling
    private val Transfer.progress get() = when (this) {
        is Transfer.Downloading -> fraction
        is Transfer.Canceling -> fraction
        else -> 0f
    }

    protected val progressListener = DlcDownloadService.ProgressListener { done, total ->
        val fraction = if (total > 0) (done / total.toFloat()).coerceIn(0f, 1f) else 0f
        transfer.update { if (it is Transfer.Downloading) Transfer.Downloading(fraction) else it }
    }
    protected val cancelChecker = DlcDownloadService.CancelChecker { transfer.value is Transfer.Canceling }

    protected abstract fun fetch(url: String): T
    protected abstract fun onDownloaded(result: T)

    protected fun fileName(url: String, fallback: String, supported: (String) -> Boolean): String {
        val name = DlcDownloadService.suggestFileName(url)?.takeIf { it.isNotBlank() }
            ?: DlcDownloadUtil.extractFileNameFromUrl(url)?.takeIf { it.isNotBlank() }
            ?: return fallback
        return if (supported(name)) name else "$name.zip"
    }

    protected fun fail(message: String) {
        transfer.value = Transfer.Failed(message)
    }

    private fun submit() {
        if (transfer.value.busy) {
            if (canCancel) transfer.update { if (it is Transfer.Downloading) Transfer.Canceling(it.fraction) else it }
            return
        }
        if (request?.isCompleted == false) return
        val source = field.getValue().trim()
        if (source.isBlank()) return fail(tr("dlc_manager.update.url_empty"))
        transfer.value = Transfer.Downloading()
        updatePage()
        val client = Minecraft.getInstance()
        request = clientScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { fetch(source) }
            } catch (error: CancellationException) {
                transfer.value = Transfer.Idle
                throw error
            } catch (error: Exception) {
                if (client.screen !== this@DlcUrlPageScreen) {
                    transfer.value = Transfer.Idle
                    return@launch
                }
                val detail = error.message ?: if (showProgress) "download failed" else error.javaClass.simpleName
                fail(if (canCancel && error is DlcDownloadService.DownloadCanceledException) {
                    tr("dlc_manager.pack.url_canceled")
                } else {
                    tr("dlc_manager.update.url_failed", detail)
                })
                return@launch
            }
            transfer.value = Transfer.Idle
            if (client.screen === this@DlcUrlPageScreen) onDownloaded(result)
        }
    }

    final override fun removed() {
        request?.cancel()
        if (transfer.value !is Transfer.Canceling) transfer.value = Transfer.Idle
        super.removed()
    }

    final override fun buildPage() {
        val form = node(content, "div", "page-dialog")
        val row = node(form, "div", "url-input-row")
        val prompt = tr("$prefix.url_prompt")
        field = input(row, "", url, "url") { url = it }.apply {
            setAttribute("placeholder", prompt)
            setAttribute("aria-label", prompt)
        }
        paste = action(row, tr("dlc_manager.update.url_paste")) {
            val clipboard: String? = Minecraft.getInstance().keyboardHandler.clipboard
            url = clipboard?.trim() ?: return@action
            field.setValue(url)
        }
        download = action(footer, tr("dlc_manager.update.url_download"), ::submit)
        download.getElement().setAttribute("class", "button primary")
        frame = transfer.value
        updateControls()
        live(form, {
            when (val state = frame) {
                Transfer.Idle -> null
                is Transfer.Downloading -> tr("$prefix.url_downloading")
                is Transfer.Canceling -> tr("dlc_manager.pack.canceling")
                is Transfer.Failed -> if (showProgress) null else state.message
            }
        }, "page-message")
        if (showProgress) {
            live(form, { (frame as? Transfer.Failed)?.message }, "page-message error")
            val status = node(form, "div", "url-download-status")
            showWhen(status) { frame.busy }
            progress(status) { frame.progress.toDouble() }
            live(status, { "${(frame.progress * 100.0).roundToInt()}%" }, "page-description")
        }
    }

    final override fun updatePage() {
        val previous = frame
        frame = transfer.value
        if (previous::class != frame::class) updateControls()
    }

    private fun updateControls() {
        if (frame.busy) field.setAttribute("disabled", "") else field.removeAttribute("disabled")
        paste.setEnabled(!frame.busy)
        download.setEnabled(!frame.busy || canCancel && frame is Transfer.Downloading)
        if (canCancel) {
            paste.getElement().setAttribute("style", if (frame.busy) "display:none" else "")
            download.setDisplayString(when (frame) {
                is Transfer.Downloading -> tr("dlc_manager.pack.cancel")
                is Transfer.Canceling -> tr("dlc_manager.pack.canceling")
                else -> tr("dlc_manager.update.url_download")
            })
        }
    }

    override fun shouldCloseOnEsc() = !transfer.value.busy
}
