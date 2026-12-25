package com.cozooo.dlc_manager.bootstrap

import org.junit.jupiter.api.parallel.ResourceLock
import org.junit.jupiter.api.parallel.Resources
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

@ResourceLock(Resources.LOCALE)
class DlcBootstrapI18nTest {
    @Test
    fun progressMessagesFollowLanguageChangesAndKeepLookupKeysLocaleIndependent() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            assertEquals("正在安装必要资源：地图", DlcBootstrapI18n.text("INSTALLING", "地图"))
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("Applying required resource: Map", DlcBootstrapI18n.text("INSTALLING", "Map"))
            assertEquals("dlc_manager.bootstrap.missing", DlcBootstrapI18n.text("MISSING"))
        } finally {
            Locale.setDefault(original)
        }
    }
}
