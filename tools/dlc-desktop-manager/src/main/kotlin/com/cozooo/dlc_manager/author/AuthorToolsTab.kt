package com.cozooo.dlc_manager.author

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import dev.nucleusframework.application.NucleusWindow
import dev.nucleusframework.core.runtime.Platform
import dev.nucleusframework.webview.web.LoadingState
import dev.nucleusframework.webview.web.WebContent
import dev.nucleusframework.webview.web.WebView
import dev.nucleusframework.webview.web.WebViewFactoryParam
import dev.nucleusframework.webview.web.WebViewState
import dev.nucleusframework.webview.web.defaultWebViewFactory
import dev.nucleusframework.webview.web.rememberWebViewNavigator
import dev.nucleusframework.webview.web.rememberWebViewState
import dev.nucleusframework.window.tao.NativeView
import dev.nucleusframework.window.tao.TaoCursorIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

internal fun mapCssCursorToTaoIcon(cssCursor: String?): Int {
    val raw = cssCursor?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val keyword = raw.substringAfterLast(',').trim()
    return when (keyword) {
        "pointer" -> TaoCursorIcon.HAND
        "text", "vertical-text" -> TaoCursorIcon.TEXT
        "crosshair" -> TaoCursorIcon.CROSSHAIR
        "ew-resize", "col-resize", "e-resize", "w-resize" -> TaoCursorIcon.EW_RESIZE
        "ns-resize", "row-resize", "n-resize", "s-resize" -> TaoCursorIcon.NS_RESIZE
        "nesw-resize", "ne-resize", "sw-resize" -> TaoCursorIcon.NESW_RESIZE
        "nwse-resize", "nw-resize", "se-resize" -> TaoCursorIcon.NWSE_RESIZE
        "move", "all-scroll" -> TaoCursorIcon.MOVE
        "grab" -> TaoCursorIcon.GRAB
        "grabbing" -> TaoCursorIcon.GRABBING
        "not-allowed", "no-drop" -> TaoCursorIcon.NOT_ALLOWED
        "wait" -> TaoCursorIcon.WAIT
        "progress" -> TaoCursorIcon.PROGRESS
        "help" -> TaoCursorIcon.HELP
        else -> TaoCursorIcon.DEFAULT
    }
}

@Stable
class AuthorToolsController(
    val scope: CoroutineScope,
    private val windowProvider: () -> NucleusWindow?,
) {
    private var server: DcEditorHostServer? = null
    private var evalJs: ((String) -> Unit)? = null
    private var currentLocale: String = DcEditorHostServer.normalizeLocale(I18n.currentLanguage)

    @Volatile
    internal var editorVisible: Boolean = false

    @Volatile
    private var lastAppliedCursorIcon: Int = TaoCursorIcon.DEFAULT

    var editorUrl by mutableStateOf<String?>(null)
        private set
    var isBundleAvailable by mutableStateOf(true)
        private set

    fun ensureStarted(locale: String? = null) {
        currentLocale = DcEditorHostServer.normalizeLocale(locale ?: I18n.currentLanguage)
        val existing = server
        if (existing != null && editorUrl != null) return
        val host = existing ?: DcEditorHostServer(
            lookup = ModLookupService(),
            dialogs = DcEditorHostServer.DesktopFileDialogBridge(windowProvider),
            onCursorChange = ::applyWebViewCursor,
            localeProvider = { currentLocale },
        ).also { server = it }
        isBundleAvailable = host.isBundleAvailable()
        if (isBundleAvailable) {
            editorUrl = host.indexUrl(currentLocale)
        }
    }

    internal fun attachJsEvaluator(evaluator: ((String) -> Unit)?) {
        evalJs = evaluator
    }

    internal fun applyWebViewCursor(cssCursor: String) {
        if (Platform.Current != Platform.MacOS || !editorVisible) return
        val icon = mapCssCursorToTaoIcon(cssCursor)
        if (icon == lastAppliedCursorIcon) return
        scope.launch(Dispatchers.Main) {
            if (!editorVisible || icon == lastAppliedCursorIcon) return@launch
            val handle = windowProvider()?.unsafe?.taoHandle ?: return@launch
            lastAppliedCursorIcon = icon
            MacOsWebViewBridge.setCursorIcon(handle, icon)
        }
    }

    internal fun resetWebViewCursor() {
        if (Platform.Current != Platform.MacOS || lastAppliedCursorIcon == TaoCursorIcon.DEFAULT) return
        scope.launch(Dispatchers.Main) {
            if (lastAppliedCursorIcon == TaoCursorIcon.DEFAULT) return@launch
            val handle = windowProvider()?.unsafe?.taoHandle ?: return@launch
            lastAppliedCursorIcon = TaoCursorIcon.DEFAULT
            MacOsWebViewBridge.setCursorIcon(handle, TaoCursorIcon.DEFAULT)
        }
    }

    fun setLocale(locale: String) {
        val normalized = DcEditorHostServer.normalizeLocale(locale)
        currentLocale = normalized
        val evaluator = evalJs ?: return
        evaluator(buildLocaleScript(normalized))
    }

    fun shutdown() {
        editorVisible = false
        evalJs = null
        lastAppliedCursorIcon = TaoCursorIcon.DEFAULT
        server?.stop()
        server = null
        editorUrl = null
    }

    companion object {
        internal fun buildLocaleScript(locale: String): String {
            val normalized = DcEditorHostServer.normalizeLocale(locale)
            return "(() => {" +
                "const locale = '$normalized';" +
                "const apply = () => {" +
                "const setter = window.__dlcEditorSetLocale;" +
                "if (typeof setter === 'function') setter(locale);" +
                "window.dispatchEvent(new CustomEvent('dlc-editor-locale', { detail: locale }));" +
                "return typeof setter === 'function';" +
                "};" +
                "if (apply()) return;" +
                "let attempts = 0;" +
                "const timer = window.setInterval(() => {" +
                "if (apply() || ++attempts >= 40) window.clearInterval(timer);" +
                "}, 50);" +
                "})();"
        }
    }
}

@Composable
fun AuthorToolsView(
    controller: AuthorToolsController,
    hidden: Boolean,
) {
    val lang by I18n.language.collectAsState()

    LaunchedEffect(controller) {
        controller.ensureStarted(lang)
    }

    val url = controller.editorUrl
    if (!controller.isBundleAvailable) {
        Box(
            modifier = Modifier.fillMaxSize().background(DlcColors.Bg).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .background(DlcColors.Panel, RoundedCornerShape(10.dp))
                    .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(10.dp))
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("DC Editor", style = LocalDlcTextStyles.current.title)
                Text(
                    "DC Editor frontend is not included in this build.",
                    style = LocalDlcTextStyles.current.muted,
                )
            }
        }
        return
    }

    if (url == null) {
        Box(
            modifier = Modifier.fillMaxSize().background(DlcColors.Bg),
            contentAlignment = Alignment.Center,
        ) {
            Text(I18n.tr("dlc_manager.status.loading"), style = LocalDlcTextStyles.current.muted)
        }
        return
    }

    SideEffect { controller.editorVisible = !hidden }
    LaunchedEffect(hidden) {
        if (hidden) {
            controller.resetWebViewCursor()
        }
    }

    val webViewModifier = if (hidden) Modifier.size(0.dp) else Modifier.fillMaxSize()
    if (Platform.Current == Platform.MacOS) {
        val macWebView = remember(url) {
            val webState = WebViewState(WebContent.Url(url)).apply {
                webSettings.isJavaScriptEnabled = true
                webSettings.backgroundColor = DlcColors.Bg
            }
            defaultWebViewFactory(WebViewFactoryParam(state = webState))
        }
        LaunchedEffect(macWebView, url) {
            macWebView.loadUrl(url)
        }
        DisposableEffect(controller, macWebView) {
            controller.attachJsEvaluator { script -> macWebView.evaluateJavaScript(script) {} }
            onDispose {
                controller.attachJsEvaluator(null)
                macWebView.destroy()
            }
        }
        LaunchedEffect(macWebView, lang, hidden) {
            if (hidden) {
                controller.setLocale(lang)
                return@LaunchedEffect
            }
            var waits = 0
            while (macWebView.isLoading() && waits < 60) {
                delay(50)
                waits++
            }
            controller.setLocale(lang)
        }
        Box(modifier = Modifier.fillMaxSize().background(DlcColors.Bg)) {
            if (MacOsWebViewBridge.isCreated(macWebView)) {
                NativeView(
                    factory = { requireNotNull(MacOsWebViewBridge.asPlatformViewOrNull(macWebView)) },
                    modifier = webViewModifier,
                    placedAsOverlay = true,
                )
            }
        }
        return
    }

    val state = rememberWebViewState(
        url = url,
        extraSettings = {
            isJavaScriptEnabled = true
            backgroundColor = DlcColors.Bg
        },
    )
    val navigator = rememberWebViewNavigator(coroutineScope = controller.scope)

    DisposableEffect(controller, navigator) {
        controller.attachJsEvaluator { script -> navigator.evaluateJavaScript(script, null) }
        onDispose { controller.attachJsEvaluator(null) }
    }

    LaunchedEffect(state.loadingState, lang) {
        if (state.loadingState is LoadingState.Finished) {
            controller.setLocale(lang)
        }
    }

    // Keep the native WebView alive in composition when Compose overlays are active
    // or the author workspace is inactive so unsaved editor state is preserved.
    Box(modifier = Modifier.fillMaxSize().background(DlcColors.Bg)) {
        WebView(
            state = state,
            modifier = webViewModifier,
            navigator = navigator,
        )
    }
}
