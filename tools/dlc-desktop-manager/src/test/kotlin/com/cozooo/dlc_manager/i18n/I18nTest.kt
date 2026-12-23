package com.cozooo.dlc_manager.i18n

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class I18nTest {
    @AfterTest
    fun tearDown() {
        I18n.setLanguage(I18n.FALLBACK_LANG)
        I18n.clearCache()
    }

    @Test
    fun normalizeLanguageAcceptsSupportedCodes() {
        assertEquals("en_us", I18n.normalizeLanguage("en_us"))
        assertEquals("en_us", I18n.normalizeLanguage("EN-US"))
        assertEquals("zh_cn", I18n.normalizeLanguage("zh_cn"))
        assertEquals("zh_cn", I18n.normalizeLanguage("zh-CN"))
        assertNull(I18n.normalizeLanguage("fr_fr"))
        assertNull(I18n.normalizeLanguage(""))
        assertNull(I18n.normalizeLanguage(null))
    }

    @Test
    fun setLanguageUpdatesStateFlowAndFallsBack() {
        I18n.setLanguage("zh-CN")
        assertEquals("zh_cn", I18n.currentLanguage)
        assertEquals("zh_cn", I18n.language.value)

        I18n.setLanguage("unsupported")
        assertEquals("en_us", I18n.currentLanguage)
    }

    @Test
    fun parseJsonExtractsStringEntriesAndIgnoresBadJson() {
        val parsed = I18n.parseJson("""{"a":"hello","b":"world","n":42}""")
        assertEquals(mapOf("a" to "hello", "b" to "world"), parsed)
        assertTrue(I18n.parseJson("{broken").isEmpty())
    }

    @Test
    fun trLoadsMergedEnglishAndChineseKeys() {
        val en = I18n.translations("en_us")
        val zh = I18n.translations("zh_cn")
        assertTrue(en.isNotEmpty(), "en_us.json should be loaded on classpath")
        assertTrue(zh.isNotEmpty(), "zh_cn.json should be loaded on classpath")
        assertEquals("missing.test.key", I18n.trFor("en_us", "missing.test.key"))
        assertEquals("", I18n.trFor("en_us", "   "))
    }
}
