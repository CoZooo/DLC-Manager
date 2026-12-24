package com.cozooo.dlc_manager.platform

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.server.ServerConnectionStore
import com.cozooo.dlc_manager.server.ServerConnectionTab
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopConfigTest {
    @TempDir
    lateinit var temp: Path

    private val file get() = temp.resolve("desktop.dc")

    @Test
    fun sharedUpdatesPreserveCommentsOtherSectionsAndUnknownSettings() {
        file.writeText("# User setting\n[general]\nfuture  =  \"untouched\"\n")
        val config = DesktopConfig(file)
        val library = LauncherLibrary(DesktopConfig(file))
        library.setAuthorShortcut(true)
        config.setLanguage("zh_cn")
        DownloadProxySettings(DownloadProxyMode.OFF, "localhost:7890").save(config)
        assertTrue(file.readText().contains("# User setting"))
        assertTrue(file.readText().contains("future  =  \"untouched\""))
        assertTrue(library.read().authorShortcutEnabled)
        assertEquals("zh_cn", DesktopConfig(file).language())
        config.setLanguage(null)
        assertNull(config.language())
        assertEquals("http://localhost:7890", DownloadProxySettings.read(config).address)
    }

    @Test
    fun malformedOrInvalidSettingsAreNotOverwritten() {
        val config = DesktopConfig(file)
        for (text in listOf(
            "[appearance]\nlayout = \"broken\"\n",
            "[library]\ndirectories = [42]\n",
            "[server]\nport = 65537\n",
            "[general]\nauthorShortcut = [\n",
        )) {
            file.writeText(text)
            assertTrue(runCatching { config.setLanguage("zh_cn") }.isFailure)
            assertEquals(text, file.readText())
        }
        file.writeText("[general]\nlanguage = \"en_us\"\n")
        assertFailsWith<IllegalArgumentException> { config.setLanguage("bad") }
        assertEquals("en_us", config.language())
    }

    @Test
    fun connectionSettingsExcludeThePassword() {
        val config = DesktopConfig(file)
        val scope = TestScope()
        scope.cancel()
        val connection = ServerConnectionTab(ServerConnectionStore(scope), config)
        connection.updateName("Test")
        connection.updateHost("localhost")
        connection.updatePort("25585")
        connection.updatePassword("session-only")
        connection.connectCurrent()
        assertFalse(connection.saveFailed)
        val document = DcDocuments.read(file)
        assertEquals("Test", document.getString("server", "name"))
        assertEquals("localhost", document.getString("server", "host"))
        assertEquals(25585, document.get("server", "port").asInt())
        assertFalse(file.readText().contains("session-only"))
        assertEquals("", ServerConnectionTab(ServerConnectionStore(scope), config).password)
    }
}
