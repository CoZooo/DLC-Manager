package com.cozooo.dlc_manager.theme

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.FontHinting
import androidx.compose.ui.text.FontRasterizationSettings
import androidx.compose.ui.text.FontSmoothing
import dev.nucleusframework.core.runtime.Platform
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalTextApi::class)
class DlcThemeTest {
    @OptIn(InternalComposeUiApi::class)
    @BeforeTest
    fun registerSkikoText() {
        registerSkikoComposeImplementation()
    }

    @Test
    fun macOsUsesUnhintedAntiAliasedFontRasterization() {
        val style = assertNotNull(platformTextStyleFor(Platform.MacOS))
        val paragraphStyle = assertNotNull(style.paragraphStyle)
        assertEquals(
            FontRasterizationSettings(
                smoothing = FontSmoothing.AntiAlias,
                hinting = FontHinting.None,
                subpixelPositioning = true,
                autoHintingForced = false,
            ),
            paragraphStyle.fontRasterizationSettings,
        )
    }

    @Test
    fun windowsAndLinuxKeepPlatformDefaultTextStyle() {
        assertNull(platformTextStyleFor(Platform.Windows))
        assertNull(platformTextStyleFor(Platform.Linux))
    }

    @Test
    fun allDlcTextStylesApplyCurrentPlatformTextStyle() {
        val expected = platformTextStyleFor()
        val styles = DlcTextStyles()
        listOf(
            styles.hero,
            styles.title,
            styles.modalTitle,
            styles.sectionTitle,
            styles.body,
            styles.bodyStrong,
            styles.muted,
            styles.caption,
            styles.mono,
        ).forEach { style ->
            assertEquals(expected, style.platformStyle)
        }
    }
}
