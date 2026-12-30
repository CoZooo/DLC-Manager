package com.cozooo.dlc_manager.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles

private val IndeterminateBarShape = RoundedCornerShape(1.dp)

@Composable
fun DlcTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    singleLine: Boolean = true,
    isPassword: Boolean = false,
    textStyle: TextStyle = LocalDlcTextStyles.current.body,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val borderColor = when {
        focused -> if (DlcColors.launcher) DlcColors.TextMuted else DlcColors.Accent
        enabled && hovered -> DlcColors.BorderHover
        else -> DlcColors.BorderStrong
    }
    val haloColor = if (focused) DlcColors.FocusHalo else DlcColors.FocusHalo.copy(alpha = 0f)

    val state = rememberDlcTextFieldState(value, onValueChange)

    val fieldModifier = modifier
        .defaultMinSize(minHeight = 32.dp)
        .alpha(if (enabled) 1f else 0.6f)
        .border(BorderStroke(2.dp, haloColor), DlcColors.shapes.focus)
        .padding(2.dp)
        .background(DlcColors.Panel, DlcColors.shapes.control)
        .border(BorderStroke(1.dp, borderColor), DlcColors.shapes.control)
        .hoverable(interactionSource, enabled)
        .padding(horizontal = 8.dp, vertical = 6.dp)
    val decorator = TextFieldDecorator { innerTextField ->
        Box(
            contentAlignment = Alignment.CenterStart,
        ) {
            if (state.text.isEmpty() && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    style = textStyle.copy(color = DlcColors.TextMuted),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            innerTextField()
        }
    }

    if (isPassword) {
        BasicSecureTextField(
            state = state,
            modifier = fieldModifier,
            enabled = enabled,
            textStyle = textStyle.copy(color = DlcColors.Text),
            cursorBrush = SolidColor(DlcColors.Accent),
            interactionSource = interactionSource,
            textObfuscationMode = TextObfuscationMode.Hidden,
            decorator = decorator,
        )
    } else {
        BasicTextField(
            state = state,
            modifier = fieldModifier,
            enabled = enabled,
            lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.Default,
            textStyle = textStyle.copy(color = DlcColors.Text),
            cursorBrush = SolidColor(DlcColors.Accent),
            interactionSource = interactionSource,
            decorator = decorator,
        )
    }
}

@Composable
internal fun rememberDlcTextFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    val state = rememberTextFieldState(initialText = value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentValue by rememberUpdatedState(value)
    val pendingEchoes = remember { ArrayDeque<String>() }

    LaunchedEffect(state) {
        var previous = state.text.toString()
        snapshotFlow { state.text.toString() }.collect { current ->
            if (current != previous) {
                previous = current
                if (current != currentValue) {
                    if (pendingEchoes.size >= 16) pendingEchoes.removeFirst()
                    pendingEchoes.addLast(current)
                    currentOnValueChange(current)
                }
            }
        }
    }
    LaunchedEffect(value) {
        val echoIndex = pendingEchoes.indexOf(value)
        if (echoIndex >= 0) {
            repeat(echoIndex + 1) { pendingEchoes.removeFirst() }
        } else if (state.text.toString() != value) {
            pendingEchoes.clear()
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    return state
}

@Composable
fun <T> DlcDropdown(
    selected: T,
    options: List<T>,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pill: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = if (pill) DlcColors.shapes.pill else DlcColors.shapes.control

    val bg = when {
        pill && !enabled -> DlcColors.PanelMuted.copy(alpha = 0f)
        DlcColors.launcher && enabled && (expanded || focused) -> DlcColors.RowSelectedNeutral
        DlcColors.launcher && enabled && hovered -> DlcColors.RowHover
        pill && (hovered || expanded) -> DlcColors.AccentHover
        pill -> DlcColors.PanelMuted
        else -> DlcColors.Panel
    }
    val borderColor = when {
        pill && !enabled -> Color.Transparent
        DlcColors.launcher && enabled && (expanded || focused || hovered) -> DlcColors.BorderHover
        DlcColors.launcher -> DlcColors.BorderStrong
        pill && (hovered || expanded) -> Color(0xFF91B5E8)
        pill -> Color(0xFFC8D7F0)
        expanded -> DlcColors.Accent
        enabled && hovered -> DlcColors.BorderHover
        else -> DlcColors.BorderStrong
    }
    val fgColor = if (pill) DlcColors.Accent else DlcColors.Text

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (pill) 30.dp else 32.dp)
                .alpha(if (enabled || pill) 1f else 0.55f)
                .clip(shape)
                .background(bg, shape)
                .then(if (borderColor.alpha > 0f) Modifier.border(BorderStroke(1.dp, borderColor), shape) else Modifier)
                .hoverable(interactionSource, enabled)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                ) { expanded = true }
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (pill && !enabled) Arrangement.Center else Arrangement.SpaceBetween,
        ) {
            Text(
                text = label(selected),
                style = LocalDlcTextStyles.current.body.copy(
                    color = fgColor,
                    fontWeight = if (pill) FontWeight.Medium else FontWeight.Normal,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!pill || enabled) {
                Text(
                    text = "▾",
                    style = LocalDlcTextStyles.current.caption.copy(color = if (pill) fgColor else DlcColors.TextMuted),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = DlcColors.shapes.menu,
            containerColor = DlcColors.Panel,
            border = BorderStroke(1.dp, DlcColors.Border),
            modifier = Modifier.widthIn(min = 120.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val itemInteraction = remember(option) { MutableInteractionSource() }
                val itemHovered by itemInteraction.collectIsHoveredAsState()
                val itemBg = when {
                    isSelected && itemHovered -> DlcColors.RowSelected
                    isSelected -> DlcColors.AccentSoft
                    itemHovered -> DlcColors.RowHover
                    else -> DlcColors.Panel
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            text = label(option),
                            style = if (isSelected) {
                                LocalDlcTextStyles.current.bodyStrong.copy(color = if (pill) DlcColors.Accent else DlcColors.Text)
                            } else {
                                LocalDlcTextStyles.current.body
                            },
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                    interactionSource = itemInteraction,
                    modifier = Modifier
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .clip(DlcColors.shapes.menuItem)
                        .background(itemBg),
                )
            }
        }
    }
}

@Composable
fun DlcCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    indeterminate: Boolean = false,
    label: String? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val state = when {
        indeterminate -> ToggleableState.Indeterminate
        checked -> ToggleableState.On
        else -> ToggleableState.Off
    }
    val boxFill = if (state == ToggleableState.Off) DlcColors.Panel else DlcColors.Accent
    val boxBorder = when {
        enabled && focused && !hovered -> DlcColors.TextMuted
        state != ToggleableState.Off -> Color.Transparent
        enabled && hovered -> DlcColors.BorderHover
        else -> DlcColors.BorderStrong
    }

    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.52f)
            .then(
                if (onCheckedChange != null) {
                    Modifier
                        .hoverable(interactionSource, enabled)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            enabled = enabled,
                        ) { onCheckedChange(!checked) }
                        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .background(boxFill, DlcColors.shapes.badge)
                .border(BorderStroke(1.dp, boxBorder), DlcColors.shapes.badge),
            contentAlignment = Alignment.Center,
        ) {
            when (state) {
                ToggleableState.On -> Canvas(modifier = Modifier.size(11.dp)) {
                    val path = Path().apply {
                        moveTo(size.width * 0.14f, size.height * 0.52f)
                        lineTo(size.width * 0.40f, size.height * 0.78f)
                        lineTo(size.width * 0.88f, size.height * 0.24f)
                    }
                    drawPath(
                        path = path,
                        color = DlcColors.OnAccent,
                        style = Stroke(width = 1.9f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                ToggleableState.Indeterminate -> Box(
                    Modifier
                        .size(width = 8.dp, height = 2.dp)
                        .background(DlcColors.OnAccent, IndeterminateBarShape),
                )
                ToggleableState.Off -> Unit
            }
        }
        if (label != null) {
            Text(
                text = label,
                style = LocalDlcTextStyles.current.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
