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
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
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

// The desktop application has one window. Canvas and non-composable model code also
// use this palette, so changes are observable without rebuilding workspace controllers.
var DlcColors by mutableStateOf(DlcPalette())
    private set

fun applyPalette(theme: String, style: String) {
    DlcColors = DlcPalette(theme == "dark", style)
}

class DlcShapes internal constructor(style: String) {
    private val original = style == "original"
    private val radius = when (style) {
        "original" -> 6.dp
        "industrial" -> 2.dp
        "arcade" -> 12.dp
        else -> 10.dp
    }
    val control = RoundedCornerShape(radius)
    val focus = RoundedCornerShape(radius + 2.dp)
    val icon = if (original) RoundedCornerShape(8.dp) else control
    val action = if (style == "classic") RoundedCornerShape(50) else control
    val row = RoundedCornerShape(if (original) 5.dp else (radius - 2.dp).coerceAtLeast(2.dp))
    val inset = if (original) control else row
    val panel = RoundedCornerShape(if (original || style == "industrial") radius + 2.dp else radius + 4.dp)
    val dialog = RoundedCornerShape(when (style) {
        "original" -> 10.dp
        "industrial" -> 4.dp
        else -> radius + 6.dp
    })
    val compactDialog = if (original) panel else dialog
    val menu = if (original) dialog else panel
    val menuItem = if (original) RoundedCornerShape(7.dp) else row
    val tab = RoundedCornerShape(topStart = radius, topEnd = radius)
    val pill = if (original || style == "classic") RoundedCornerShape(50) else control
    val badge = RoundedCornerShape(if (original) 4.dp else (radius / 2).coerceAtLeast(2.dp))
    val artwork = if (original) RoundedCornerShape(12.dp) else control
    val material = if (original) Shapes() else Shapes(
        extraSmall = badge, small = control, medium = panel, large = dialog, extraLarge = dialog,
    )
}

data class DlcPalette(val dark: Boolean = false, val style: String = "classic") {
    private fun shade(day: Long, night: Long) = Color(if (dark) night else day)
    val shapes = DlcShapes(style)
    val launcher = style != "original"
    val LauncherAccent = when (style) {
        "original" -> Color(0xFF8BB9FF)
        "industrial" -> Color(0xFF70E3C0)
        "arcade" -> Color(0xFFFF89BD)
        else -> Color(0xFFFFDD50)
    }
    val OnAccent = if (dark) Color(0xFF17181A) else Color.White
    val Bg = shade(0xFFF5F7FB, 0xFF191A1C)
    val Panel = shade(0xFFFFFFFF, 0xFF222427)
    val PanelMuted = shade(0xFFF8FAFC, 0xFF1D1F22)
    val StatusBg = shade(0xFFEEF2F8, 0xFF17181B)
    val Border = shade(0xFFD8DEE8, 0xFF373A40)
    val BorderStrong = shade(0xFFB9C3D3, 0xFF535861)
    val BorderHover = if (launcher) shade(0xFF8791A3, 0xFF80858D) else Color(0xFF9FB0C9)
    val SelectionBorder = if (launcher) BorderHover else Color(0xFFBBD3FF)
    val Text = shade(0xFF172033, 0xFFF3F3F3)
    val TextMuted = shade(0xFF667085, 0xFFB8BDC7)
    val Neutral = shade(0xFF596579, 0xFFCBD0DA)
    val Accent = if (dark) LauncherAccent else when (style) {
        "original" -> Color(0xFF2563EB)
        "industrial" -> Color(0xFF007B64)
        "arcade" -> Color(0xFFBB2867)
        else -> Color(0xFF946000)
    }
    val AccentDark = when {
        dark -> Accent.copy(alpha = 0.87f)
        style == "original" -> Color(0xFF1D4ED8)
        else -> Accent.copy(alpha = 0.9f)
    }
    val AccentSoft = androidx.compose.ui.graphics.lerp(Panel, Accent, 0.15f)
    val AccentHover = androidx.compose.ui.graphics.lerp(Panel, Accent, 0.09f)
    val RowHover = shade(0xFFF1F5FB, 0xFF303339)
    val RowSelected = AccentSoft
    val RowSelectedNeutral = shade(0xFFEEF0F3, 0xFF36393F)
    val FileRowHover = shade(0xFFF4F8FF, 0xFF30343A)
    val FileRowSelected = AccentSoft
    val RowAccentEnabled = Color(0xFF4CAF50)
    val RowAccentPending = Color(0xFFFFC24A)
    val ToggleOnBg = shade(0xFFF4FBF8, 0xFF1D3932)
    val ToggleOnBorder = shade(0xFF8DC7AD, 0xFF357561)
    val TogglePendingText = shade(0xFF8A5700, 0xFFFFD471)
    val TogglePendingBg = shade(0xFFFFF8E8, 0xFF493619)
    val TogglePendingBorder = shade(0xFFFFC24A, 0xFFC99F48)
    val PendingBadgeBg = Color(0x2EFFC24A)
    val PresetDisabledBadgeBg = Color(0x1FD04444)
    val PresetDisabledBadgeBorder = Color(0xFFD04444)
    val PresetDisabledBadgeText = shade(0xFF9F2F2F, 0xFFFF9292)
    val FocusHalo = if (launcher) Text.copy(alpha = 0.13f) else shade(0x292563EB, 0x44FFDB56)
    val TrackBg = shade(0xFFE2E8F0, 0xFF3B3D43)
    val Ok = shade(0xFF16825D, 0xFF6DD6AA)
    val OkBg = shade(0xFFE7F7F0, 0xFF1D3932)
    val OkBorder = shade(0xFFB7E3D1, 0xFF305D4F)
    val Warn = shade(0xFFB86B00, 0xFFFFCA6A)
    val WarnBg = shade(0xFFFFF4E5, 0xFF473B28)
    val WarnBorder = shade(0xFFF2D0A4, 0xFF795F37)
    val Error = shade(0xFFC03434, 0xFFFF8A8B)
    val ErrorBg = shade(0xFFFFF0F0, 0xFF452426)
    val ErrorBorder = shade(0xFFE8B4B4, 0xFF783739)
    val DangerBorder = shade(0xFFE1A6A6, 0xFF91494B)
    val DangerHoverBg = shade(0xFFFFF5F5, 0xFF452426)
    val OverlayScrim = shade(0x6B172033, 0x99000000)
    val TooltipBg = Color(0xF5111827)
    val TooltipText = Color(0xFFF8FAFC)
    val TooltipBorder = Color(0x1FFFFFFF)
    val ScrollThumb = shade(0x42475467, 0x56B1B9C9)
    val ScrollThumbHover = shade(0x6B475467, 0x99B1B9C9)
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

private fun materialColors() = (if (DlcColors.dark) darkColorScheme() else lightColorScheme()).copy(
    primary = DlcColors.Accent,
    onPrimary = DlcColors.OnAccent,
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

private fun materialTypography(dlcTextStyles: DlcTextStyles) = Typography(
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

private fun scrollbarStyle() = ScrollbarStyle(
    minimalHeight = 24.dp,
    thickness = 8.dp,
    shape = RoundedCornerShape(999.dp),
    hoverDurationMillis = 220,
    unhoverColor = DlcColors.ScrollThumb,
    hoverColor = DlcColors.ScrollThumbHover,
)

@Composable
fun DlcTheme(content: @Composable () -> Unit) {
    val palette = DlcColors
    val styles = remember(palette) { DlcTextStyles() }
    CompositionLocalProvider(
        LocalDlcTextStyles provides styles,
        LocalScrollbarStyle provides remember(palette) { scrollbarStyle() },
    ) {
        MaterialTheme(
            colorScheme = remember(palette) { materialColors() },
            shapes = palette.shapes.material,
            typography = remember(styles) { materialTypography(styles) },
            content = content,
        )
    }
}
