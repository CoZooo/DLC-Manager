package com.cozooo.dlc_manager.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.rememberWindowState
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.author.update.InstallRehearsal
import com.cozooo.dlc_manager.client.download.DlcHttpClient
import com.cozooo.dlc_manager.core.DlcDcDefinition
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.ProvideI18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.GameLaunch
import com.cozooo.dlc_manager.author.PackExtensionView
import com.cozooo.dlc_manager.platform.LauncherLibrary
import com.cozooo.dlc_manager.platform.LauncherSnapshot
import com.cozooo.dlc_manager.platform.LocalDownloadProxy
import com.cozooo.dlc_manager.platform.SingleInstance
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.theme.DlcTheme
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.DlcModalHost
import com.cozooo.dlc_manager.ui.components.ModalContent
import com.cozooo.dlc_manager.ui.components.ModalController
import com.cozooo.dlc_manager.ui.components.LocalClipboardWriter
import com.cozooo.dlc_manager.ui.components.loadResourcePainter
import com.cozooo.dlc_manager.ui.overlays.ConfigOverlay
import com.cozooo.dlc_manager.ui.overlays.ManagerSettingsOverlay
import com.cozooo.dlc_manager.ui.overlays.NoticeOverlay
import com.cozooo.dlc_manager.ui.overlays.RequiredInstallerOverlay
import com.sun.net.httpserver.HttpServer
import dev.nucleusframework.application.DecoratedWindow
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.core.runtime.Platform
import dev.nucleusframework.window.NucleusDecoratedWindowTheme
import dev.nucleusframework.window.WindowAppearance
import dev.nucleusframework.window.WindowAppearanceMode
import dev.nucleusframework.window.WindowBackground
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.datatransfer.StringSelection
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Path
import kotlin.io.path.isDirectory

fun main(args: Array<String>) {
    if (args.contentEquals(arrayOf(InstallRehearsal.ARGUMENT))) {
        InstallRehearsal.runChild()
        return
    }
    LocalDownloadProxy.install()
    if (args.contentEquals(arrayOf("--self-test"))) {
        val document = DcDocuments.readText("[appearance]\nlayout = \"launcher\"\n")
        check(DlcDcDefinition.register("desktop").validate(document).valid())
        check(I18n.translations("zh_cn").containsKey("dlc_manager.launcher.library"))
        check(AppController::class.java.getResource("/author-tools/dc-editor/index.html") != null)
        check(AppController::class.java.getResource(appIconPath) != null)
        val modal = ModalController()
        modal.confirm(I18n.tr("dlc_manager.home.author_title"), I18n.tr("dlc_manager.author.draft_unsaved")) {}
        check((modal.active as? ModalContent.Dialog)?.actions?.size == 2)
        checkCatalogClient()
        println("DLC Desktop Manager self-test passed")
        return
    }
    val game = GameLaunch.directory(args)
    val instance = SingleInstance.acquireOrForward(game) ?: return
    instance.use {
        val library = LauncherLibrary()
        val initial = runCatching { if (game == null) library.read() else library.selectGameInstance(game) }
        initial.getOrDefault(LauncherSnapshot()).applyAppearance()
        try {
            runDesktop(args, library, initial, instance)
        } finally {
            DlcHttpClient.close()
        }
    }
}

private fun checkCatalogClient() {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    var attempts = 0
    server.createContext("/catalog") { exchange ->
        exchange.use { it.sendResponseHeaders(if (++attempts == 1) 503 else 204, -1) }
    }
    try {
        server.start()
        val response = DlcHttpClient.request(
            "http://127.0.0.1:${server.address.port}/catalog", connectTimeoutMs = 3000, requestTimeoutMs = 5000,
        )
        check(response.statusCode == 204 && attempts == 2)
    } finally {
        server.stop(0)
        DlcHttpClient.close()
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun runDesktop(
    args: Array<String>,
    library: LauncherLibrary,
    initial: Result<LauncherSnapshot>,
    instance: SingleInstance,
) {
    nucleusApplication(args = args) {
        val windowState = rememberWindowState(width = 1280.dp, height = 720.dp)
        val appIcon = remember { loadResourcePainter(appIconPath, FilterQuality.Medium) }
        val scope = rememberCoroutineScope()
        val controller = remember {
            AppController(scope, DesktopPlatformProvider(), library = library, initialLibrary = initial)
        }
        var closing by remember { mutableStateOf(false) }
        val requestClose: () -> Unit = {
            if (!closing) {
                closing = true
                scope.launch {
                    val projectsSaved = runCatching {
                        withTimeoutOrNull(3000) { controller.authorUpdates.flushDraft() } == true
                    }.getOrDefault(false)
                    val editorSaved = runCatching { controller.authorTools.flushDraft() }.getOrDefault(false)
                    closing = false
                    if (controller.authorUpdates.writing) {
                        controller.modalController.alert(
                            I18n.tr("dlc_manager.home.author_title"),
                            I18n.tr("dlc_manager.author.update.exit_busy"),
                        )
                    } else if (projectsSaved && editorSaved) {
                        exitApplication()
                    } else {
                        controller.modalController.confirm(
                            I18n.tr("dlc_manager.home.author_title"),
                            I18n.tr(if (!projectsSaved) "dlc_manager.author.update.exit_failed" else "dlc_manager.author.draft_unsaved"),
                            confirmText = I18n.tr("dlc_manager.close"),
                            cancelText = I18n.tr("dlc_manager.common.cancel"),
                            richText = false,
                        ) { exitApplication() }
                    }
                }
            }
        }

        DisposableEffect(controller) {
            onDispose { controller.shutdown() }
        }

        DlcTheme {
            ProvideI18n {
                val windowTitle = tr("dlc_manager.window_title")
                NucleusDecoratedWindowTheme(isDark = DlcColors.dark) {
                    DecoratedWindow(
                        onCloseRequest = requestClose,
                        state = windowState,
                        undecorated = true,
                        title = windowTitle,
                        icon = appIcon,
                        minimumSize = DpSize(840.dp, 520.dp),
                    ) {
                        WindowAppearance(if (DlcColors.dark) WindowAppearanceMode.Dark else WindowAppearanceMode.Light)
                        WindowBackground(DlcColors.Bg)

                        val clipboard = LocalClipboard.current
                        val copyToClipboard: (String) -> Unit = remember(clipboard, scope) {
                            { text ->
                                scope.launch {
                                    runCatching { clipboard.setClipEntry(ClipEntry(StringSelection(text))) }
                                }
                            }
                        }

                        LaunchedEffect(nucleusWindow) {
                            controller.windowProvider = { nucleusWindow }
                            controller.copyToClipboard = copyToClipboard
                            nucleusWindow.setMinimumSize(DpSize(840.dp, 520.dp))
                            instance.requests.collectLatest { path ->
                                nucleusWindow.setMinimized(false)
                                snapshotFlow { controller.workspaceNavigationAllowed }.first { it }
                                controller.acceptGameLaunch(path)
                            }
                        }

                        CompositionLocalProvider(LocalClipboardWriter provides copyToClipboard) {
                            Box(Modifier.fillMaxSize().background(DlcColors.Bg)) {
                                val artwork = rememberPackImage(controller.launcher.selected?.background?.takeIf {
                                    !controller.launcher.originalLayout && controller.launcher.backdropMode != "none"
                                })
                                if (controller.showingLauncherHome && artwork.painter != null) LauncherBackdrop(artwork.painter)
                                Column(Modifier.fillMaxSize()) {
                                    LauncherTitleBar(controller, nucleusWindow, appIcon, requestClose)
                                    AppRoot(controller, hasArtwork = artwork.loading || artwork.painter != null)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun AppRoot(controller: AppController, hasArtwork: Boolean) {
    val statusText by controller.statusText.collectAsState()
    val dropTarget = remember(controller) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                if (controller.choosingDirectory || controller.requiredInstaller.isBlocking || controller.modalController.isShowing ||
                    controller.activeOverlay !in listOf(ActiveOverlay.None, ActiveOverlay.Library)) return false
                val dir = extractFirstDirectory(event) ?: return false
                controller.scope.launch { controller.acceptDirectory(dir) }
                return true
            }
        }
    }

    var lastOverlay by remember { mutableStateOf<ActiveOverlay>(ActiveOverlay.None) }
    if (controller.activeOverlay != ActiveOverlay.None) {
        lastOverlay = controller.activeOverlay
    }
    val overlayTransition = remember { MutableTransitionState(false) }
    overlayTransition.targetState = controller.activeOverlay != ActiveOverlay.None
    val overlayVisibleOrAnimating = overlayTransition.currentState ||
        overlayTransition.targetState ||
        controller.modalController.isVisibleOrAnimating ||
        controller.requiredInstaller.isBlocking
    val overlaySwallow = remember { MutableInteractionSource() }
    // Keep an opened editor mounted while switching workspaces so the session survives the round trip.
    val keepAuthorWarm = remember { Platform.Current == Platform.MacOS || Platform.Current == Platform.Windows }
    var authorVisited by remember { mutableStateOf(false) }
    if (controller.currentView == ViewMode.AUTHOR) {
        authorVisited = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .dragAndDropTarget(
                shouldStartDragAndDrop = {
                    !controller.requiredInstaller.isBlocking && !controller.choosingDirectory &&
                        controller.currentView != ViewMode.AUTHOR
                },
                target = dropTarget,
            ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (!keepAuthorWarm) {
                    AnimatedContent(
                        targetState = controller.currentView,
                        transitionSpec = {
                            fadeIn(tween(180, easing = DlcMotion.StandardEasing)) togetherWith
                                fadeOut(tween(120, easing = DlcMotion.StandardEasing))
                        },
                        label = "workspaceView",
                    ) { view ->
                        when (view) {
                            ViewMode.HOME -> HomeScreen(controller, hasArtwork)
                            ViewMode.LOCAL -> LocalWorkspaceScreen(controller)
                            ViewMode.REMOTE -> RemoteWorkspaceScreen(controller)
                            ViewMode.AUTHOR -> AuthorWorkspaceScreen(
                                controller = controller,
                                active = true,
                                overlayActive = overlayVisibleOrAnimating,
                            )
                        }
                    }
                } else {
                    if (controller.currentView != ViewMode.AUTHOR) {
                        AnimatedContent(
                            targetState = controller.currentView,
                            transitionSpec = {
                                fadeIn(tween(180, easing = DlcMotion.StandardEasing)) togetherWith
                                    fadeOut(tween(120, easing = DlcMotion.StandardEasing))
                            },
                            label = "workspaceView",
                        ) { view ->
                            when (view) {
                                ViewMode.HOME -> HomeScreen(controller, hasArtwork)
                                ViewMode.LOCAL -> LocalWorkspaceScreen(controller)
                                ViewMode.REMOTE -> RemoteWorkspaceScreen(controller)
                                ViewMode.AUTHOR -> Unit
                            }
                        }
                    }
                    if (authorVisited) {
                        val authorActive = controller.currentView == ViewMode.AUTHOR
                        Box(modifier = if (authorActive) Modifier.fillMaxSize() else Modifier.size(0.dp)) {
                            AuthorWorkspaceScreen(
                                controller = controller,
                                active = authorActive,
                                overlayActive = overlayVisibleOrAnimating,
                            )
                        }
                    }
                }
            }
            if (!controller.showingLauncherHome) {
                HorizontalDivider(color = DlcColors.Border)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DlcColors.StatusBg)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = statusText,
                        style = LocalDlcTextStyles.current.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        AnimatedVisibility(
            visibleState = overlayTransition,
            enter = fadeIn(tween(160, easing = DlcMotion.StandardEasing)),
            exit = fadeOut(tween(130, easing = DlcMotion.StandardEasing)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(DlcColors.OverlayScrim)
                    .clickable(interactionSource = overlaySwallow, indication = null) {}
                    .padding(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier.animateEnterExit(
                        enter = scaleIn(initialScale = 0.96f, animationSpec = tween(200, easing = DlcMotion.StandardEasing)),
                        exit = scaleOut(targetScale = 0.97f, animationSpec = tween(130, easing = DlcMotion.StandardEasing)),
                    ),
                ) {
                    when (val overlay = lastOverlay) {
                        ActiveOverlay.None -> Unit
                        ActiveOverlay.Library -> PackLibraryOverlay(controller)
                        is ActiveOverlay.PackPage -> if (controller.activeOverlay == overlay) {
                            PackExtensionView(overlay.page, controller::dismissOverlay) { action ->
                                controller.requestPageAction(overlay.page, action)
                            }
                        }
                        ActiveOverlay.ManagerSettings -> ManagerSettingsOverlay(
                            provider = controller.provider,
                            onLanguageChanged = controller::notifyLanguageChanged,
                            launcher = controller.launcher,
                            onThemeChanged = { controller.setAppearance(theme = it) },
                            onStyleChanged = { controller.setAppearance(style = it) },
                            onBackdropChanged = { controller.setAppearance(backdrop = it) },
                            onAuthorShortcutChanged = controller::setAuthorShortcut,
                            onDismiss = controller::dismissOverlay,
                        )
                        is ActiveOverlay.Config -> ConfigOverlay(
                            model = overlay.model,
                            descriptionKey = overlay.descriptionKey,
                            saveKey = overlay.saveKey,
                            cancelKey = overlay.cancelKey,
                            modalController = controller.modalController,
                            onSaved = overlay.onSaved,
                            onDismiss = controller::dismissOverlay,
                        )
                        is ActiveOverlay.Notice -> NoticeOverlay(
                            config = overlay.config,
                            allowNeverShow = overlay.allowNeverShow,
                            onClosed = {
                                controller.dismissOverlay()
                                overlay.onClosed()
                            },
                        )
                    }
                }
            }
        }

        if (controller.choosingDirectory) {
            Box(Modifier.fillMaxSize().background(DlcColors.OverlayScrim)
                .clickable(interactionSource = overlaySwallow, indication = null) {}, Alignment.Center) {
                Text(launcherText("selecting"), style = LocalDlcTextStyles.current.bodyStrong,
                    modifier = Modifier.background(DlcColors.Panel, DlcColors.shapes.panel).padding(18.dp))
            }
        }
        DlcModalHost(controller.modalController)
        RequiredInstallerOverlay(controller.requiredInstaller)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun extractFirstDirectory(event: DragAndDropEvent): Path? {
    val files = runCatching {
        val data = event.dragData()
        if (data is DragData.FilesList) {
            data.readFiles().mapNotNull { uriStr ->
                runCatching { Path.of(URI.create(uriStr)).toAbsolutePath().normalize() }.getOrNull()
                    ?: runCatching { Path.of(uriStr).toAbsolutePath().normalize() }.getOrNull()
            }
        } else {
            emptyList()
        }
    }.getOrDefault(emptyList())
    return files.firstOrNull { it.isDirectory() }
}
