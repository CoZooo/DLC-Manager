package com.cozooo.dlc_manager.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.LauncherPack
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.DlcPlainTooltipBox
import com.cozooo.dlc_manager.ui.components.Glyph
import com.cozooo.dlc_manager.ui.components.LauncherIconButton
import com.cozooo.dlc_manager.ui.components.ToolIcon
import com.cozooo.dlc_manager.ui.components.decodeImageBitmap
import dev.nucleusframework.application.NucleusWindow
import dev.nucleusframework.window.windowDragArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

internal val railWidth = 76.dp
internal const val appIconPath = "/assets/dlc_manager/textures/gui/icon.png"

@Composable
internal fun launcherText(key: String) = tr("dlc_manager.launcher.$key")

@Composable
internal fun LauncherTitleBar(controller: AppController, window: NucleusWindow, icon: Painter?, close: () -> Unit) {
    val home = controller.currentView == ViewMode.HOME
    val author = controller.currentView == ViewMode.AUTHOR
    val workspaceBar = author || (!home && !controller.launcher.originalLayout)
    val maximized by window.maximizedFlow.collectAsState()
    val hint = remember { mutableStateOf<String?>(null) }
    Row(
        Modifier.fillMaxWidth().height(when {
            controller.showingLauncherHome -> 60.dp
            home -> 44.dp
            workspaceBar -> 52.dp
            else -> 38.dp
        }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (controller.showingLauncherHome) {
            LauncherBrand(controller, icon, hint)
        } else if (workspaceBar) {
            Spacer(Modifier.width(8.dp))
            ToolIcon(Glyph.ArrowLeft, tr("dlc_manager.workspace.back"),
                enabled = controller.workspaceNavigationAllowed, titleHint = hint, onClick = controller::showHome)
            val title = when (controller.currentView) {
                ViewMode.LOCAL -> "dlc_manager.workspace.local_title"
                ViewMode.REMOTE -> "dlc_manager.workspace.remote_title"
                else -> "dlc_manager.home.author_title"
            }
            Text(tr(title), style = LocalDlcTextStyles.current.modalTitle, modifier = Modifier.padding(start = 8.dp))
        } else {
            Text(tr("dlc_manager.window_title"), style = LocalDlcTextStyles.current.bodyStrong,
                modifier = Modifier.padding(start = 16.dp))
        }
        Box(Modifier.weight(1f).fillMaxHeight().windowDragArea(), Alignment.Center) {
            hint.value?.let { label ->
                var visible by remember(label) { mutableStateOf(false) }
                LaunchedEffect(label) {
                    delay(220)
                    visible = true
                }
                if (visible) {
                    Text(
                        label,
                        modifier = Modifier.background(DlcColors.TooltipBg, DlcColors.shapes.control)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        style = LocalDlcTextStyles.current.caption,
                        color = DlcColors.TooltipText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val size = when {
            home -> 44.dp
            workspaceBar -> 40.dp
            else -> 36.dp
        }
        if (workspaceBar) {
            if (controller.currentView == ViewMode.REMOTE) {
                RemoteStatus(controller)
                Spacer(Modifier.width(12.dp))
            }
            ToolIcon(Glyph.Settings2, tr("dlc_manager.manager_settings.title"), size,
                enabled = controller.workspaceNavigationAllowed, titleHint = hint, onClick = controller::openManagerSettings)
        }
        ToolIcon(
            Glyph.ArrowLeftRight,
            launcherText(if (controller.launcher.originalLayout) "switch_to_launcher" else "switch_to_original"),
            size,
            enabled = controller.workspaceNavigationAllowed,
            titleHint = hint,
            onClick = controller::switchManagerLayout,
        )
        ToolIcon(Glyph.Minus, launcherText("minimize"), size, titleHint = hint) { window.setMinimized(true) }
        ToolIcon(if (maximized) Glyph.Copy else Glyph.Square, launcherText(if (maximized) "restore" else "maximize"), size, titleHint = hint) {
            window.setMaximized(!maximized)
        }
        ToolIcon(Glyph.X, tr("dlc_manager.close"), size, danger = true, titleHint = hint, onClick = close)
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun LauncherBrand(controller: AppController, icon: Painter?, hint: MutableState<String?>) {
    Box(Modifier.width(railWidth).fillMaxHeight().background(DlcColors.StatusBg), Alignment.Center) {
        if (!controller.canUseAuthorShortcut) {
            BrandImage(icon, tr("dlc_manager.window_title"))
        } else {
            LauncherIconButton(
                label = tr("dlc_manager.home.author_title"),
                size = 46.dp,
                enabled = true,
                onClick = controller::openAuthorShortcut,
                titleHint = hint,
            ) { BrandImage(icon, null) }
        }
    }
}

@Composable
private fun BrandImage(icon: Painter?, description: String?) {
    if (icon == null) {
        Text("DLC", style = LocalDlcTextStyles.current.bodyStrong)
        return
    }
    // Trim the original mod artwork's white margins only in the launcher rail.
    val outline = RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 15.dp, bottomEnd = 15.dp)
    Image(icon, description, Modifier.size(36.dp).clip(outline).scale(1.28f))
}

internal data class PackImage(val painter: Painter?, val loading: Boolean = false)

@Composable
internal fun rememberPackImage(path: Path?) = key(path) {
    val image by produceState(PackImage(null, loading = path != null)) {
        val painter = withContext(Dispatchers.IO) {
            path?.let {
                runCatching {
                    Files.newInputStream(it).use { input ->
                        val limit = 12 * 1024 * 1024
                        val bytes = input.readNBytes(limit + 1)
                        if (bytes.size <= limit) decodeImageBitmap(bytes)?.let(::BitmapPainter) else null
                    }
                }.getOrNull()
            }
        }
        value = PackImage(painter)
    }
    image
}

@Composable
internal fun PackIcon(pack: LauncherPack, selected: Boolean, onClick: () -> Unit) {
    val shape = DlcColors.shapes.icon
    val image = rememberPackImage(pack.icon).painter
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val fill = when {
        pressed || selected -> DlcColors.AccentSoft
        hover -> DlcColors.AccentHover
        focused -> DlcColors.RowSelectedNeutral
        else -> DlcColors.Panel
    }
    DlcPlainTooltipBox(pack.name + "\n" + pack.path) {
        Box(
            Modifier.size(46.dp).clip(shape)
                .background(fill)
                .border(1.dp, DlcColors.Border, shape)
                .hoverable(interaction).pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = pack.name }
                .clickable(interaction, indication = null, role = Role.Button, onClick = onClick).padding(4.dp),
            Alignment.Center,
        ) {
            if (image != null) {
                Image(image, null, Modifier.fillMaxSize().clip(shape), contentScale = ContentScale.Fit)
            } else {
                Text(pack.name.take(2), color = if (pack.available) DlcColors.Text else DlcColors.Error,
                    maxLines = 1, fontSize = 14.sp, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
