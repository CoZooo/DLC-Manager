package com.cozooo.dlc_manager.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun DlcToolbar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DlcColors.Panel)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
        HorizontalDivider(color = DlcColors.Border)
    }
}

@Composable
fun DlcActionPanel(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalDivider(color = DlcColors.Border)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DlcColors.PanelMuted)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
fun DlcProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier.width(200.dp),
) {
    val pillShape = RoundedCornerShape(999.dp)
    if (progress == null || progress < 0f || progress.isNaN()) {
        val transition = rememberInfiniteTransition(label = "indeterminateProgress")
        val offsetFraction by transition.animateFloat(
            initialValue = -0.36f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1150, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "indeterminateOffset",
        )
        BoxWithConstraints(
            modifier = modifier
                .height(10.dp)
                .clip(pillShape)
                .background(DlcColors.TrackBg, pillShape),
        ) {
            val segmentWidth = maxWidth * 0.36f
            val xOffset = maxWidth * offsetFraction
            Box(
                modifier = Modifier
                    .offset(x = xOffset)
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .background(DlcColors.Accent, pillShape),
            )
        }
    } else {
        val animatedFraction by animateFloatAsState(
            targetValue = progress.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 180, easing = DlcMotion.StandardEasing),
            label = "determinateProgress",
        )
        Box(
            modifier = modifier
                .height(10.dp)
                .clip(pillShape)
                .background(DlcColors.TrackBg, pillShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedFraction)
                    .fillMaxHeight()
                    .background(DlcColors.Accent, pillShape),
            )
        }
    }
}

@Composable
fun DlcSettingsButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val bg = when {
        pressed -> DlcColors.AccentSoft
        hovered -> DlcColors.PanelMuted
        else -> DlcColors.Panel
    }
    val focused by interactionSource.collectIsFocusedAsState()
    val border = when {
        hovered || pressed -> if (DlcColors.launcher) DlcColors.BorderHover else Color(0xFFAAB6C8)
        focused -> DlcColors.TextMuted
        else -> DlcColors.BorderStrong
    }
    val shape = DlcColors.shapes.icon
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(shape)
            .background(bg, shape)
            .border(BorderStroke(1.dp, border), shape)
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center,
    ) {
        GearIcon(color = DlcColors.Text)
    }
}

private val TabIndicatorShape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)

@Composable
private fun TabStripIndicator(
    leftPx: () -> Float,
    widthPx: () -> Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val width = widthPx()
    if (width > 0f) {
        Box(
            modifier = modifier
                .offset { IntOffset(leftPx().roundToInt(), 0) }
                .width(with(density) { width.toDp() })
                .height(2.dp)
                .background(DlcColors.Accent, TabIndicatorShape),
        )
    }
}

@Composable
fun <T> DlcTabStrip(
    tabs: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val bounds = remember { mutableStateMapOf<T, Pair<Float, Float>>() }
    val indicatorLeft = remember { Animatable(0f) }
    val indicatorWidth = remember { Animatable(0f) }
    val selectedBounds = bounds[selected]

    LaunchedEffect(selectedBounds) {
        val target = selectedBounds ?: return@LaunchedEffect
        val springSpec = spring<Float>(dampingRatio = 0.86f, stiffness = 420f)
        if (indicatorWidth.value <= 0f) {
            indicatorLeft.snapTo(target.first)
            indicatorWidth.snapTo(target.second)
        } else {
            launch { indicatorLeft.animateTo(target.first, springSpec) }
            launch { indicatorWidth.animateTo(target.second, springSpec) }
        }
    }

    Column(modifier = modifier.fillMaxWidth().background(DlcColors.Panel)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    tabs.forEach { tab ->
                        val isSelected = tab == selected
                        val interactionSource = remember(tab) { MutableInteractionSource() }
                        val hovered by interactionSource.collectIsHoveredAsState()
                        val focused by interactionSource.collectIsFocusedAsState()
                        val tabBg = when {
                            isSelected -> DlcColors.PanelMuted
                            focused -> DlcColors.RowSelectedNeutral
                            hovered && DlcColors.launcher -> DlcColors.RowHover
                            else -> DlcColors.Panel
                        }
                        val tabTextColor = when {
                            isSelected -> DlcColors.Text
                            hovered -> DlcColors.Text
                            else -> DlcColors.TextMuted
                        }
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 34.dp)
                                .background(tabBg, DlcColors.shapes.tab)
                                .hoverable(interactionSource)
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    role = Role.Tab,
                                ) { onSelect(tab) }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .onGloballyPositioned { coords ->
                                    val pair = coords.positionInParent().x to coords.size.width.toFloat()
                                    if (bounds[tab] != pair) bounds[tab] = pair
                                }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label(tab),
                                style = LocalDlcTextStyles.current.bodyStrong.copy(
                                    color = tabTextColor,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                TabStripIndicator(
                    leftPx = { indicatorLeft.value },
                    widthPx = { indicatorWidth.value },
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }
            if (trailing != null) {
                Row(
                    modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = trailing,
                )
            }
        }
        HorizontalDivider(color = DlcColors.Border)
    }
}
