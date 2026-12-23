package com.cozooo.dlc_manager.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.FontHinting
import androidx.compose.ui.text.FontRasterizationSettings
import androidx.compose.ui.text.FontSmoothing
import androidx.compose.ui.text.PlatformParagraphStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nucleusframework.core.runtime.Platform

object DlcMotion {
    val StandardEasing: Easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
    const val FastDurationMs = 130
    const val MediumDurationMs = 200
    const val ExpandDurationMs = 240

    fun colorSpec(durationMs: Int = FastDurationMs): FiniteAnimationSpec<Color> =
        tween(durationMs, easing = StandardEasing)

    val tabIndicatorSpec: SpringSpec<Dp> =
        spring(dampingRatio = 0.86f, stiffness = 420f)

    val expandSpec: FiniteAnimationSpec<IntSize> =
        tween(ExpandDurationMs, easing = StandardEasing)
}

object DlcColors {
    val Bg = Color(0xFFF5F7FB)
    val Panel = Color(0xFFFFFFFF)
    val PanelMuted = Color(0xFFF8FAFC)
    val StatusBg = Color(0xFFEEF2F8)
    val Border = Color(0xFFD8DEE8)
    val BorderStrong = Color(0xFFB9C3D3)
    val Text = Color(0xFF172033)
    val TextMuted = Color(0xFF667085)
    val Neutral = Color(0xFF596579)
    val Accent = Color(0xFF2563EB)
    val AccentDark = Color(0xFF1D4ED8)
    val AccentSoft = Color(0xFFE8F0FF)
    val AccentHover = Color(0xFFEEF4FF)
    val RowHover = Color(0xFFF1F5FB)
    val RowSelected = Color(0xFFE7F0FF)
    val RowSelectedNeutral = Color(0xFFEEF0F3)
    val FileRowHover = Color(0xFFF4F8FF)
    val FileRowSelected = Color(0xFFEAF2FF)
    val RowAccentEnabled = Color(0xFF4CAF50)
    val RowAccentPending = Color(0xFFFFC24A)
    val ToggleOnBg = Color(0xFFF4FBF8)
    val ToggleOnBorder = Color(0xFF8DC7AD)
    val TogglePendingText = Color(0xFF8A5700)
    val TogglePendingBg = Color(0xFFFFF8E8)
    val TogglePendingBorder = Color(0xFFFFC24A)
    val PendingBadgeBg = Color(0x2EFFC24A)
    val PresetDisabledBadgeBg = Color(0x1FD04444)
    val PresetDisabledBadgeBorder = Color(0xFFD04444)
    val PresetDisabledBadgeText = Color(0xFF9F2F2F)
    val FocusHalo = Color(0x292563EB)
    val TrackBg = Color(0xFFE2E8F0)
    val Ok = Color(0xFF16825D)
    val OkBg = Color(0xFFE7F7F0)
    val OkBorder = Color(0xFFB7E3D1)
    val Warn = Color(0xFFB86B00)
    val WarnBg = Color(0xFFFFF4E5)
    val WarnBorder = Color(0xFFF2D0A4)
    val Error = Color(0xFFC03434)
    val ErrorBg = Color(0xFFFFF0F0)
    val ErrorBorder = Color(0xFFE8B4B4)
    val DangerBorder = Color(0xFFE1A6A6)
    val DangerHoverBg = Color(0xFFFFF5F5)
    val OverlayScrim = Color(0x6B172033)
    val TooltipBg = Color(0xF5111827)
    val TooltipText = Color(0xFFF8FAFC)
    val TooltipBorder = Color(0x1FFFFFFF)
    val ScrollThumb = Color(0x42475467)
    val ScrollThumbHover = Color(0x6B475467)
}

object DlcFonts {
    val sans: FontFamily = FontFamily.Default
    val mono: FontFamily = FontFamily.Monospace
}

@OptIn(ExperimentalTextApi::class)
internal fun platformTextStyleFor(platform: Platform = Platform.Current): PlatformTextStyle? =
    if (platform == Platform.MacOS) {
        PlatformTextStyle(
            spanStyle = null,
            paragraphStyle = PlatformParagraphStyle(
                fontRasterizationSettings = FontRasterizationSettings(
                    smoothing = FontSmoothing.AntiAlias,
                    hinting = FontHinting.None,
                    subpixelPositioning = true,
                    autoHintingForced = false,
                ),
            ),
        )
    } else {
        null
    }

private val defaultPlatformTextStyle: PlatformTextStyle? by lazy { platformTextStyleFor() }

data class DlcTextStyles(
    val hero: TextStyle = TextStyle(
        fontFamily = DlcFonts.sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        color = DlcColors.Text,
        platformStyle = defaultPlatformTextStyle,
    ),
    val title: TextStyle = TextStyle(
        fontFamily = DlcFonts.sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        color = DlcColors.Text,
        platformStyle = defaultPlatformTextStyle,
    ),
    val modalTitle: TextStyle = TextStyle(
        fontFamily = DlcFonts.sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        color = DlcColors.Text,
        platformStyle = defaultPlatformTextStyle,
    ),
    val sectionTitle: TextStyle = TextStyle(
        fontFamily = DlcFonts.sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        color = DlcColors.Text,
        platformStyle = defaultPlatformTextStyle,
    ),
    val body: TextStyle = TextStyle(
        fontFamily = DlcFonts.sans,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = DlcColors.Text,
        platformStyle = defaultPlatformTextStyle,
    ),
    val bodyStrong: TextStyle = TextStyle(
        fontFamily = DlcFonts.sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = DlcColors.Text,
        platformStyle = defaultPlatformTextStyle,
    ),
    val muted: TextStyle = TextStyle(
        fontFamily = DlcFonts.sans,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = DlcColors.TextMuted,
        platformStyle = defaultPlatformTextStyle,
    ),
    val caption: TextStyle = TextStyle(
        fontFamily = DlcFonts.sans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = DlcColors.TextMuted,
        platformStyle = defaultPlatformTextStyle,
    ),
    val mono: TextStyle = TextStyle(
        fontFamily = DlcFonts.mono,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        color = DlcColors.Neutral,
        platformStyle = defaultPlatformTextStyle,
    ),
)

val LocalDlcTextStyles = staticCompositionLocalOf { dlcTextStyles }

private val dlcLightColors = lightColorScheme(
    primary = DlcColors.Accent,
    onPrimary = Color.White,
    primaryContainer = DlcColors.AccentSoft,
    onPrimaryContainer = DlcColors.Text,
    secondary = DlcColors.Neutral,
    background = DlcColors.Bg,
    onBackground = DlcColors.Text,
    surface = DlcColors.Panel,
    onSurface = DlcColors.Text,
    surfaceVariant = DlcColors.PanelMuted,
    onSurfaceVariant = DlcColors.TextMuted,
    outline = DlcColors.BorderStrong,
    outlineVariant = DlcColors.Border,
    error = DlcColors.Error,
    onError = Color.White,
)

private val dlcTextStyles: DlcTextStyles by lazy { DlcTextStyles() }

private val dlcMaterialTypography by lazy {
    Typography(
        headlineMedium = dlcTextStyles.hero,
        titleLarge = dlcTextStyles.title,
        titleMedium = dlcTextStyles.modalTitle,
        titleSmall = dlcTextStyles.sectionTitle,
        bodyLarge = dlcTextStyles.body,
        bodyMedium = dlcTextStyles.body,
        bodySmall = dlcTextStyles.caption,
        labelLarge = dlcTextStyles.bodyStrong,
        labelMedium = dlcTextStyles.caption,
    )
}

private val dlcScrollbarStyle = ScrollbarStyle(
    minimalHeight = 24.dp,
    thickness = 8.dp,
    shape = RoundedCornerShape(999.dp),
    hoverDurationMillis = 220,
    unhoverColor = DlcColors.ScrollThumb,
    hoverColor = DlcColors.ScrollThumbHover,
)

@Composable
fun DlcTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalDlcTextStyles provides dlcTextStyles,
        LocalScrollbarStyle provides dlcScrollbarStyle,
    ) {
        MaterialTheme(
            colorScheme = dlcLightColors,
            typography = dlcMaterialTypography,
            content = content,
        )
    }
}
