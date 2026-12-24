package com.cozooo.dlc_manager.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles

enum class ButtonVariant {
    DEFAULT,
    PRIMARY,
    DANGER,
    GHOST,
    TOGGLE_ON,
    TOGGLE_OFF,
    TOGGLE_PENDING,
}

@Composable
fun DlcButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: ButtonVariant = ButtonVariant.DEFAULT,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = DlcColors.shapes.control

    val (targetBg, targetBorder, targetFg) = when (variant) {
        ButtonVariant.PRIMARY -> Triple(
            when {
                !enabled -> DlcColors.Accent
                pressed || hovered -> DlcColors.AccentDark
                else -> DlcColors.Accent
            },
            Color.Transparent,
            DlcColors.OnAccent,
        )
        ButtonVariant.DANGER -> Triple(
            if (enabled && (hovered || pressed)) DlcColors.DangerHoverBg else DlcColors.Panel,
            if (enabled && (hovered || pressed)) Color(0xFFD88F8F) else DlcColors.DangerBorder,
            DlcColors.Error,
        )
        ButtonVariant.GHOST -> Triple(
            if (enabled && (hovered || pressed)) DlcColors.AccentHover else DlcColors.AccentHover.copy(alpha = 0f),
            DlcColors.BorderStrong.copy(alpha = 0f),
            DlcColors.TextMuted,
        )
        ButtonVariant.TOGGLE_ON -> Triple(
            when {
                !enabled -> DlcColors.ToggleOnBg
                pressed -> DlcColors.OkBg
                hovered -> DlcColors.OkBg
                else -> DlcColors.ToggleOnBg
            },
            if (enabled && hovered) Color(0xFF6BB595) else DlcColors.ToggleOnBorder,
            DlcColors.Ok,
        )
        ButtonVariant.TOGGLE_OFF -> Triple(
            when {
                !enabled -> DlcColors.Panel
                pressed -> DlcColors.AccentSoft
                hovered -> DlcColors.RowHover
                else -> DlcColors.Panel
            },
            if (enabled && hovered) DlcColors.BorderHover else DlcColors.BorderStrong,
            DlcColors.Neutral,
        )
        ButtonVariant.TOGGLE_PENDING -> Triple(
            when {
                !enabled -> DlcColors.TogglePendingBg
                pressed -> DlcColors.WarnBg
                hovered -> DlcColors.WarnBg
                else -> DlcColors.TogglePendingBg
            },
            if (DlcColors.launcher) DlcColors.BorderStrong else DlcColors.TogglePendingBorder,
            DlcColors.TogglePendingText,
        )
        ButtonVariant.DEFAULT -> Triple(
            when {
                !enabled -> DlcColors.Panel
                pressed -> DlcColors.AccentSoft
                hovered -> DlcColors.RowHover
                else -> DlcColors.Panel
            },
            if (enabled && hovered) DlcColors.BorderHover else DlcColors.BorderStrong,
            DlcColors.Text,
        )
    }

    val border = if (enabled && focused && !pressed && !hovered) DlcColors.TextMuted else targetBorder
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 32.dp)
            .alpha(if (enabled) 1f else 0.52f)
            .clip(shape)
            .background(targetBg)
            .then(if (border.alpha > 0f) Modifier.border(BorderStroke(1.dp, border), shape) else Modifier)
            .hoverable(interactionSource, enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides targetFg) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

@Composable
fun DlcButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: ButtonVariant = ButtonVariant.DEFAULT,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
) {
    DlcButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        variant = variant,
        contentPadding = contentPadding,
    ) {
        Text(
            text = text,
            style = LocalDlcTextStyles.current.bodyStrong.copy(
                color = LocalContentColor.current,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
