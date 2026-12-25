package com.cozooo.dlc_manager.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles

enum class ChipTone { OK, WARN, ERROR, INFO, NEUTRAL }

@Composable
fun DlcStatusChip(
    text: String,
    tone: ChipTone,
    modifier: Modifier = Modifier,
) {
    val background = when (tone) {
        ChipTone.OK -> DlcColors.Ok
        ChipTone.WARN -> DlcColors.Warn
        ChipTone.ERROR -> DlcColors.Error
        ChipTone.INFO -> DlcColors.Accent
        ChipTone.NEUTRAL -> DlcColors.Neutral
    }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 54.dp)
            .background(background, DlcColors.shapes.pill)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = LocalDlcTextStyles.current.caption.copy(
                color = DlcColors.OnAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private data class TypeBadgePalette(
    val bg: Color,
    val border: Color,
    val fg: Color,
)

private fun paletteForType(type: DlcType?): TypeBadgePalette = when (type) {
    DlcType.MOD -> TypeBadgePalette(
        bg = Color(0xFFEEF8F2),
        border = Color(0xFF93CFAE),
        fg = Color(0xFF145A37),
    )
    DlcType.RESOURCE_PACK -> TypeBadgePalette(
        bg = Color(0xFFEEF4FF),
        border = Color(0xFF9DB8EE),
        fg = Color(0xFF244B8F),
    )
    DlcType.DATA_PACK -> TypeBadgePalette(
        bg = Color(0xFFFFF4E7),
        border = Color(0xFFE5B16E),
        fg = Color(0xFF8A5700),
    )
    DlcType.TACZ_PACK -> TypeBadgePalette(
        bg = Color(0xFFF4EFFF),
        border = Color(0xFFB9A1E8),
        fg = Color(0xFF573399),
    )
    else -> TypeBadgePalette(
        bg = Color(0xFFF2F4F7),
        border = Color(0xFFC7CED8),
        fg = Color(0xFF4B5565),
    )
}

@Composable
fun DlcTypeBadge(
    type: DlcType?,
    text: String,
    modifier: Modifier = Modifier,
) {
    val palette = paletteForType(type)
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 88.dp, minHeight = 28.dp)
            .background(palette.bg, DlcColors.shapes.row)
            .border(BorderStroke(1.dp, palette.border), DlcColors.shapes.row)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = LocalDlcTextStyles.current.caption.copy(
                color = palette.fg,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun DlcInlineBadge(
    text: String,
    bg: Color,
    border: Color,
    fg: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .background(bg, DlcColors.shapes.badge)
            .border(BorderStroke(1.dp, border), DlcColors.shapes.badge)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = LocalDlcTextStyles.current.caption.copy(
                color = fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
