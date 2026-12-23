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
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.rememberWindowState
import com.cozooo.dlc_manager.i18n.ProvideI18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.theme.DlcTheme
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.DlcModalHost
import com.cozooo.dlc_manager.ui.components.LocalClipboardWriter
import com.cozooo.dlc_manager.ui.components.loadResourcePainter
import com.cozooo.dlc_manager.ui.overlays.ConfigOverlay
import com.cozooo.dlc_manager.ui.overlays.ManagerSettingsOverlay
import com.cozooo.dlc_manager.ui.overlays.NoticeOverlay
import com.cozooo.dlc_manager.ui.overlays.RequiredInstallerOverlay
import dev.nucleusframework.application.DecoratedWindow
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.core.runtime.Platform
import dev.nucleusframework.window.DecoratedWindowDefaults
import dev.nucleusframework.window.NucleusDecoratedWindowTheme
import dev.nucleusframework.window.TitleBar
import dev.nucleusframework.window.WindowAppearance
import dev.nucleusframework.window.WindowAppearanceMode
import dev.nucleusframework.window.WindowBackground
import kotlinx.coroutines.launch
import java.awt.datatransfer.StringSelection
import java.net.URI
import java.nio.file.Path
import kotlin.io.path.isDirectory

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    nucleusApplication(args = args) {
        val windowState = rememberWindowState(width = 1100.dp, height = 720.dp)
        val appIcon = remember { loadResourcePainter("/assets/dlc_manager/textures/gui/icon.png") }
        val scope = rememberCoroutineScope()
        val controller = remember { AppController(scope) }

        val dlcWindowStyle = remember {
            val base = DecoratedWindowDefaults.lightWindowStyle()
            base.copy(colors = base.colors.copy(background = DlcColors.Bg))
        }
        val dlcTitleBarStyle = remember {
            val base = DecoratedWindowDefaults.lightTitleBarStyle()
            base.copy(
                colors = base.colors.copy(
                    background = DlcColors.Panel,
                    inactiveBackground = DlcColors.PanelMuted,
                    content = DlcColors.Text,
                    border = DlcColors.Border,
                ),
                metrics = base.metrics.copy(height = 36.dp),
            )
        }

        DisposableEffect(controller) {
            onDispose { controller.shutdown() }
        }

        DlcTheme {
            ProvideI18n {
                val windowTitle = tr("dlc_manager.window_title")
                NucleusDecoratedWindowTheme(
                    isDark = false,
                    windowStyle = dlcWindowStyle,
                    titleBarStyle = dlcTitleBarStyle,
                ) {
                    DecoratedWindow(
                        onCloseRequest = {
                            controller.shutdown()
                            exitApplication()
                        },
                        state = windowState,
                        title = windowTitle,
                        icon = appIcon,
                        minimumSize = DpSize(840.dp, 520.dp),
                    ) {
                        WindowAppearance(WindowAppearanceMode.Light)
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
                        }

                        TitleBar(style = dlcTitleBarStyle) { _ ->
                            Text(
                                text = windowTitle,
                                style = LocalDlcTextStyles.current.caption.copy(
                                    color = DlcColors.Text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            )
                        }

                        CompositionLocalProvider(LocalClipboardWriter provides copyToClipboard) {
                            AppRoot(controller)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun AppRoot(controller: AppController) {
    val statusText by controller.statusText.collectAsState()
    val dropTarget = remember(controller) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                if (controller.requiredInstaller.isBlocking) return false
                val dir = extractFirstDirectory(event) ?: return false
                controller.setLocalGameDirectory(dir, checkRequired = true, showInvalidDialog = true)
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
    val keepAuthorWarm = remember { Platform.Current == Platform.MacOS }
    var authorVisited by remember { mutableStateOf(false) }
    if (controller.currentView == ViewMode.AUTHOR) {
        authorVisited = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DlcColors.Bg)
            .dragAndDropTarget(
                shouldStartDragAndDrop = { !controller.requiredInstaller.isBlocking },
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
                            ViewMode.HOME -> HomeScreen(controller)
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
                                ViewMode.HOME -> HomeScreen(controller)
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
                        ActiveOverlay.ManagerSettings -> ManagerSettingsOverlay(
                            provider = controller.provider,
                            onLanguageChanged = controller::notifyLanguageChanged,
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
