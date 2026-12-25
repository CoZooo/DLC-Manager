package com.cozooo.dlc_manager.author

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.app.PackExtension
import com.cozooo.dlc_manager.app.PackAction
import com.cozooo.dlc_manager.app.PackPageServer
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.DlcButton
import dev.nucleusframework.webview.web.WebView
import dev.nucleusframework.webview.web.rememberWebViewNavigator
import dev.nucleusframework.webview.web.rememberWebViewState
import kotlinx.coroutines.launch

@Composable
internal fun PackExtensionView(page: PackExtension, close: () -> Unit, onAction: (PackAction) -> Unit) {
    val scope = rememberCoroutineScope()
    val dispatch by rememberUpdatedState(onAction)
    var url by remember(page) { mutableStateOf<String?>(null) }
    var failed by remember(page) { mutableStateOf(false) }
    DisposableEffect(page) {
        val server = runCatching { PackPageServer(page) { action -> scope.launch { dispatch(action) } } }.getOrNull()
        url = server?.url
        failed = server == null
        onDispose { server?.close() }
    }
    Column(Modifier.fillMaxSize().background(DlcColors.Panel)) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(page.title, Modifier.weight(1f), style = LocalDlcTextStyles.current.title,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            DlcButton(onClick = close) { Text(tr("dlc_manager.close")) }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val location = url
            when {
                failed -> Text(tr("dlc_manager.launcher.extension_error"), style = LocalDlcTextStyles.current.muted)
                location != null -> key(location) { PackWebView(location) { failed = true } }
            }
        }
    }
}

@Composable
private fun PackWebView(url: String, onError: () -> Unit) {
    val state = rememberWebViewState(url = url, extraSettings = { isJavaScriptEnabled = true })
    if (state.errorsForCurrentRequest.any { it.isFromMainFrame }) {
        LaunchedEffect(state) { onError() }
        return
    }
    WebView(state = state, modifier = Modifier.fillMaxSize(),
        navigator = rememberWebViewNavigator(coroutineScope = rememberCoroutineScope()))
}
