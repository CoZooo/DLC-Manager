package com.cozooo.dlc_manager.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles

@Composable
private fun AnimatedTooltipContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(durationMillis = 140, easing = DlcMotion.StandardEasing))
    }
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .graphicsLayer {
                alpha = progress.value
                translationY = (1f - progress.value) * 4.dp.toPx()
            }
            .background(DlcColors.TooltipBg, shape)
            .border(BorderStroke(1.dp, DlcColors.TooltipBorder), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        content()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DlcTooltipBox(
    tooltipProvider: () -> String?,
    markdown: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    TooltipArea(
        modifier = modifier,
        delayMillis = 120,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(14.dp, 18.dp)),
        tooltip = {
            val tooltip = tooltipProvider()
            if (!tooltip.isNullOrBlank()) {
                AnimatedTooltipContainer(modifier = Modifier.widthIn(max = 360.dp)) {
                    val style = LocalDlcTextStyles.current.caption.copy(
                        color = DlcColors.TooltipText,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    if (markdown) {
                        DlcMarkdownText(text = tooltip, style = style, color = DlcColors.TooltipText)
                    } else {
                        DlcFormattedText(text = tooltip, style = style, color = DlcColors.TooltipText)
                    }
                }
            }
        },
        content = content,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DlcTooltipBox(
    tooltip: String?,
    markdown: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (tooltip.isNullOrBlank()) {
        Box(modifier = modifier) { content() }
        return
    }
    DlcTooltipBox(
        tooltipProvider = { tooltip },
        markdown = markdown,
        modifier = modifier,
        content = content,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DlcPlainTooltipBox(
    tooltip: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (tooltip.isNullOrBlank()) {
        Box(modifier = modifier) { content() }
        return
    }
    TooltipArea(
        modifier = modifier,
        delayMillis = 120,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(14.dp, 18.dp)),
        tooltip = {
            AnimatedTooltipContainer(modifier = Modifier.widthIn(max = 420.dp)) {
                Text(
                    text = tooltip,
                    style = LocalDlcTextStyles.current.caption.copy(
                        color = DlcColors.TooltipText,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    ),
                )
            }
        },
        content = content,
    )
}
