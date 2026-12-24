package com.cozooo.dlc_manager.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.theme.DlcColors

@Composable
internal fun ToolIcon(
    icon: Glyph?,
    label: String,
    size: Dp = 40.dp,
    framed: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    titleHint: MutableState<String?>? = null,
    onClick: () -> Unit,
) {
    LauncherIconButton(label, size, enabled, onClick, framed, danger, titleHint) { tint ->
        if (icon != null) {
            LauncherGlyph(icon, tint, Modifier.size(if (size < 38.dp) 16.dp else 19.dp))
        } else {
            val mc = remember { loadResourcePainter("/launcher/mcmod-icon.png") }
            if (mc != null) Image(mc, null, Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun LauncherIconButton(
    label: String,
    size: Dp,
    enabled: Boolean,
    onClick: () -> Unit,
    framed: Boolean = false,
    danger: Boolean = false,
    titleHint: MutableState<String?>? = null,
    content: @Composable (Color) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val shape = DlcColors.shapes.icon
    val background = when {
        hovered && danger -> Color(0xFFD93644)
        pressed -> DlcColors.AccentSoft
        hovered -> DlcColors.AccentHover
        focused -> DlcColors.RowSelectedNeutral
        framed -> DlcColors.PanelMuted
        else -> Color.Transparent
    }
    if (titleHint != null && enabled && hovered) {
        DisposableEffect(titleHint, label) {
            titleHint.value = label
            onDispose { if (titleHint.value == label) titleHint.value = null }
        }
    }
    DlcPlainTooltipBox(if (enabled && titleHint == null) label else null) {
        Box(
            Modifier.size(size).alpha(if (enabled) 1f else 0.5f).clip(shape).background(background)
                .then(if (framed) Modifier.border(1.dp, DlcColors.Border, shape) else Modifier)
                .hoverable(interaction, enabled)
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .semantics { contentDescription = label }
                .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
            Alignment.Center,
        ) {
            val tint = when {
                hovered && danger -> Color.White
                hovered -> DlcColors.Accent
                else -> DlcColors.Text
            }
            content(tint)
        }
    }
}

// Paths from the launcher’s Lucide set (see launcher/lucide-LICENSE.txt).
internal enum class Glyph(vararg data: String) {
    ArrowLeftRight("M8 3 4 7l4 4", "M4 7h16", "m16 21 4-4-4-4", "M20 17H4"),
    Minus("M5 12h14"),
    Square("M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-14a2 2 0 0 1 2 -2Z"),
    Copy("M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-10a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2Z", "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2"),
    X("M18 6 6 18", "m6 6 12 12"),
    LayoutGrid("M4 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1 -1 1h-5a1 1 0 0 1 -1 -1v-5a1 1 0 0 1 1 -1Z", "M15 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1 -1 1h-5a1 1 0 0 1 -1 -1v-5a1 1 0 0 1 1 -1Z", "M15 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1 -1 1h-5a1 1 0 0 1 -1 -1v-5a1 1 0 0 1 1 -1Z", "M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1 -1 1h-5a1 1 0 0 1 -1 -1v-5a1 1 0 0 1 1 -1Z"),
    Settings2("M20 7h-9", "M14 17H5", "M14 17a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z", "M4 7a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z"),
    ArrowLeft("m12 19-7-7 7-7", "M19 12H5"),
    ArrowUpRight("M7 7h10v10", "M7 17 17 7"),
    Globe("M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z", "M12 2a14.5 14.5 0 0 0 0 20 14.5 14.5 0 0 0 0-20", "M2 12h20"),
    Headphones("M3 14h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a9 9 0 0 1 18 0v7a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3"),
    Gift("M4 8h16a1 1 0 0 1 1 1v2a1 1 0 0 1 -1 1h-16a1 1 0 0 1 -1 -1v-2a1 1 0 0 1 1 -1Z", "M12 8v13", "M19 12v7a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2v-7", "M7.5 8a2.5 2.5 0 0 1 0-5A4.8 8 0 0 1 12 8a4.8 8 0 0 1 4.5-5 2.5 2.5 0 0 1 0 5"),
    Layers("M12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83z", "M2 12a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 12", "M2 17a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 17"),
    Server("M4 2h16a2 2 0 0 1 2 2v4a2 2 0 0 1 -2 2h-16a2 2 0 0 1 -2 -2v-4a2 2 0 0 1 2 -2Z", "M4 14h16a2 2 0 0 1 2 2v4a2 2 0 0 1 -2 2h-16a2 2 0 0 1 -2 -2v-4a2 2 0 0 1 2 -2Z", "M6 6L6.01 6", "M6 18L6.01 18"),
    FolderOpen("m6 14 1.5-2.9A2 2 0 0 1 9.24 10H20a2 2 0 0 1 1.94 2.5l-1.54 6a2 2 0 0 1-1.95 1.5H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H18a2 2 0 0 1 2 2v2"),
    Plus("M5 12h14", "M12 5v14"),
    Trash2("M3 6h18", "M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6", "M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2", "M10 11L10 17", "M14 11L14 17"),
    FileCode2("M4 22h14a2 2 0 0 0 2-2V7l-5-5H6a2 2 0 0 0-2 2v4", "M14 2v4a2 2 0 0 0 2 2h4", "m5 12-3 3 3 3", "m9 18 3-3-3-3"),
    // Font Awesome Free 6.7.2, Copyright 2024 Fonticons, Inc., CC BY 4.0.
    QQ("M433.754 420.445c-11.526 1.393-44.86-52.741-44.86-52.741 0 31.345-16.136 72.247-51.051 101.786 16.842 5.192 54.843 19.167 45.803 34.421-7.316 12.343-125.51 7.881-159.632 4.037-34.122 3.844-152.316 8.306-159.632-4.037-9.045-15.25 28.918-29.214 45.783-34.415-34.92-29.539-51.059-70.445-51.059-101.792 0 0-33.334 54.134-44.859 52.741-5.37-.65-12.424-29.644 9.347-99.704 10.261-33.024 21.995-60.478 40.144-105.779C60.683 98.063 108.982.006 224 0c113.737.006 163.156 96.133 160.264 214.963 18.118 45.223 29.912 72.85 40.144 105.778 21.768 70.06 14.716 99.053 9.346 99.704z");

    val paths by lazy { data.map { PathParser().parsePathString(it).toPath() } }
}

@Composable
internal fun LauncherGlyph(icon: Glyph, tint: Color, modifier: Modifier) {
    Canvas(modifier) {
        val qq = icon == Glyph.QQ
        val scale = size.minDimension / if (qq) 512f else 24f
        scale(scale, scale, Offset.Zero) {
            if (qq) {
                translate(left = 32f) { drawPath(icon.paths.single(), tint) }
            } else {
                val stroke = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                icon.paths.forEach { drawPath(it, tint, style = stroke) }
            }
        }
    }
}
