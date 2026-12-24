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
import com.cozooo.dlc_manager.ui.components.ToolIcon
import com.cozooo.dlc_manager.ui.components.decodeImageBitmap
import com.cozooo.dlc_manager.ui.components.loadResourcePainter
import dev.nucleusframework.application.NucleusWindow
import dev.nucleusframework.window.windowDragArea
import kotlinx.coroutines.Dispatchers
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
    val maximized by window.maximizedFlow.collectAsState()
    Row(
        Modifier.fillMaxWidth().height(when {
            controller.showingLauncherHome -> 60.dp
            home -> 44.dp
            author -> 48.dp
            else -> 38.dp
        }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (controller.showingLauncherHome) {
            LauncherBrand(controller, icon)
        } else if (author) {
            Spacer(Modifier.width(8.dp))
            ToolIcon(Glyph.ArrowLeft, tr("dlc_manager.workspace.back"),
                enabled = controller.workspaceNavigationAllowed, onClick = controller::showHome)
            Text(tr("dlc_manager.home.author_title"), style = LocalDlcTextStyles.current.modalTitle,
                modifier = Modifier.padding(start = 8.dp))
        } else {
            Text(tr("dlc_manager.window_title"), style = LocalDlcTextStyles.current.bodyStrong,
                modifier = Modifier.padding(start = 16.dp))
        }
        Spacer(Modifier.weight(1f).fillMaxHeight().windowDragArea())
        val size = when {
            home -> 44.dp
            author -> 40.dp
            else -> 36.dp
        }
        if (author) {
            ToolIcon(Glyph.Settings2, tr("dlc_manager.manager_settings.title"), size,
                enabled = controller.workspaceNavigationAllowed, onClick = controller::openManagerSettings)
        }
        ToolIcon(
            Glyph.ArrowLeftRight,
            launcherText(if (controller.launcher.originalLayout) "switch_to_launcher" else "switch_to_original"),
            size,
            enabled = controller.workspaceNavigationAllowed,
            onClick = controller::switchManagerLayout,
        )
        ToolIcon(Glyph.Minus, launcherText("minimize"), size) { window.setMinimized(true) }
        ToolIcon(if (maximized) Glyph.Copy else Glyph.Square, launcherText(if (maximized) "restore" else "maximize"), size) {
            window.setMaximized(!maximized)
        }
        ToolIcon(Glyph.X, tr("dlc_manager.close"), size, danger = true, onClick = close)
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun LauncherBrand(controller: AppController, icon: Painter?) {
    val settings = controller.launcher
    Box(Modifier.fillMaxHeight().widthIn(min = railWidth), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.width(railWidth).fillMaxHeight().background(DlcColors.StatusBg))
        if (!settings.authorShortcutEnabled) {
            Box(Modifier.width(railWidth), Alignment.Center) {
                BrandImage(icon, tr("dlc_manager.window_title"))
            }
        } else {
            val label = tr("dlc_manager.home.author_title")
            val enabled = controller.canUseAuthorShortcut
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val focused by interaction.collectIsFocusedAsState()
            val pressed by interaction.collectIsPressedAsState()
            val shape = RoundedCornerShape(if (DlcColors.style == "industrial") 2.dp else 8.dp)
            val fill = when {
                pressed -> DlcColors.AccentSoft
                hovered || focused -> DlcColors.AccentHover
                else -> DlcColors.Panel
            }
            DlcPlainTooltipBox(if (enabled) label else null, Modifier.padding(start = 15.dp)) {
                Row(
                    Modifier.height(46.dp).clip(shape).background(fill)
                        .border(if (focused) 2.dp else 1.dp, DlcColors.Accent, shape)
                        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                        .semantics { contentDescription = label }
                        .clickable(interaction, indication = null, enabled = enabled, role = Role.Button,
                            onClick = controller::openAuthorShortcut),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(46.dp), Alignment.Center) { BrandImage(icon, null) }
                    if (settings.authorShortcutShowLabel) {
                        Text(launcherText("author"), style = LocalDlcTextStyles.current.bodyStrong,
                            color = DlcColors.Accent, modifier = Modifier.padding(start = 4.dp, end = 14.dp))
                    }
                }
            }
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

@Composable
internal fun rememberPackImage(path: Path?, fallback: String? = null) = key(path, fallback) {
    val image by produceState<Painter?>(null) {
        value = withContext(Dispatchers.IO) {
            path?.let {
                runCatching {
                    Files.newInputStream(it).use { input ->
                        val limit = 12 * 1024 * 1024
                        val bytes = input.readNBytes(limit + 1)
                        if (bytes.size <= limit) decodeImageBitmap(bytes)?.let(::BitmapPainter) else null
                    }
                }.getOrNull()
            } ?: fallback?.let { loadResourcePainter(it) }
        }
    }
    image
}

@Composable
internal fun PackIcon(pack: LauncherPack, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(if (DlcColors.style == "industrial") 2.dp else 8.dp)
    val image = rememberPackImage(pack.icon)
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    DlcPlainTooltipBox(pack.name + "\n" + pack.path) {
        Box(
            Modifier.size(46.dp).clip(shape)
                .background(if (hover) DlcColors.AccentHover else DlcColors.Panel)
                .border(if (selected) 2.dp else 1.dp, if (selected) DlcColors.Accent else DlcColors.Border, shape)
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
