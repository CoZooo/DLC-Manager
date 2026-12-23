package com.cozooo.dlc_manager.ui.overlays

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Stable
class RequiredInstallerController(private val scope: CoroutineScope) {
    private data class Request(
        val key: String,
        val install: suspend () -> Unit,
        val onReady: () -> Unit,
    )

    private val queue = ArrayDeque<Request>()
    private var current: Request? by mutableStateOf(null)

    var statusText: String by mutableStateOf("")
        private set

    var failed: Boolean by mutableStateOf(false)
        private set

    val isBlocking: Boolean
        get() = current != null

    fun ensure(key: String, install: suspend () -> Unit, onReady: () -> Unit) {
        if (current?.key == key || queue.any { it.key == key }) return
        queue.addLast(Request(key, install, onReady))
        if (current == null) startNext()
    }

    fun retry() {
        val request = current ?: return
        runRequest(request)
    }

    private fun startNext() {
        val next = queue.removeFirstOrNull() ?: run {
            current = null
            failed = false
            statusText = ""
            return
        }
        current = next
        runRequest(next)
    }

    private fun runRequest(request: Request) {
        failed = false
        statusText = I18n.tr("dlc_manager.required.installing")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { request.install() }
            }
            if (result.isSuccess) {
                startNext()
                request.onReady()
            } else {
                val err = result.exceptionOrNull()
                val msg = err?.message?.takeIf { it.isNotBlank() } ?: err?.javaClass?.simpleName.orEmpty()
                failed = true
                statusText = I18n.tr("dlc_manager.required.install_failed", msg)
            }
        }
    }
}

@Composable
fun RequiredInstallerOverlay(controller: RequiredInstallerController) {
    if (!controller.isBlocking) return
    val swallow = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DlcColors.OverlayScrim)
            .clickable(interactionSource = swallow, indication = null) {}
            .padding(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 380.dp, max = 560.dp)
                .border(BorderStroke(1.dp, Color(0x1A0F172A)), shape)
                .background(DlcColors.Panel, shape)
                .border(BorderStroke(1.dp, DlcColors.BorderStrong), shape)
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tr("dlc_manager.required.install_title"), style = LocalDlcTextStyles.current.modalTitle)
            Text(controller.statusText, style = LocalDlcTextStyles.current.body)
            if (!controller.failed) {
                DlcProgressBar(progress = null, modifier = Modifier.fillMaxWidth())
            } else {
                DlcButton(
                    text = tr("dlc_manager.required.retry"),
                    variant = ButtonVariant.PRIMARY,
                    onClick = controller::retry,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        }
    }
}
