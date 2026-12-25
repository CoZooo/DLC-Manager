package com.cozooo.dlc_manager.app

import org.junit.jupiter.api.io.TempDir
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackExtensionTest {
    @TempDir lateinit var game: Path
    private val folder get() = game.resolve("config/dlc_manager/desktop").createDirectories()

    @Test
    fun exampleRebindsBuiltInActionsAndHonorsLanguageAndWikiAvailability() {
        val example = Path.of("examples/desktop")
        Files.walk(example).use { files ->
            files.forEach { file ->
                val target = folder.resolve(example.relativize(file))
                if (Files.isDirectory(file)) target.createDirectories() else Files.copy(file, target)
            }
        }
        val layout = PackLayout.read(game, "zh_cn")
        assertEquals(listOf(PackAction.PAGE, PackAction.WIKI), layout.header.map { it.action })
        assertEquals(listOf(PackAction.PRESETS, PackAction.REMOTE), layout.actions.map { it.action })
        assertEquals("选择预设", layout.actions.first().label)
        assertFalse(layout.showLinks)
        assertEquals("探索手册", layout.available("").header.single().label)
        assertEquals("Field guide", PackLayout.read(game, "en_us").header.first().label)
        val catalog = PluginCatalog.load(game, "zh_cn", emptySet())
        val journal = catalog.layout.shortcuts.last()
        assertEquals("journal", journal.plugin?.id)
        assertEquals("出发清单", journal.label)
        assertEquals(PackAction.PAGE, journal.action)
        val disabled = setOf(pluginKey(game, "journal"))
        assertEquals(layout, PluginCatalog.load(game, "zh_cn", disabled).layout)
        assertEquals(PackAction.LOCAL, PluginCatalog.load(game, "zh_cn", disabled + pluginKey(game, "@home"))
            .layout.actions.first().action)
    }

    @Test
    fun pluginsAreOrderedAndAnInvalidPluginDoesNotBlockTheOthers() {
        fun manifest(id: String, order: Int, api: Int) {
            folder.resolve("plugins/" + id).createDirectories().resolve("plugin.dc").writeText("""
                [plugin]
                id = "$id"
                name = "$id"
                version = "1.0"
                api = $api
                priority = $order
                [home]
                title = "$id"
            """.trimIndent())
        }
        manifest("last", 20, 1)
        manifest("first", -10, 1)
        manifest("invalid", 80, 2)
        val catalog = PluginCatalog.load(game, "en_us", emptySet())
        assertEquals("last", catalog.layout.title)
        assertEquals("invalid", catalog.entries.single { it.invalid }.name)
        assertEquals("first", PluginCatalog.load(game, "en_us", setOf(pluginKey(game, "last"))).layout.title)
    }

    @Test
    fun emptySlotsHideControlsAndUnknownActionsCannotInvokeHostFunctions() {
        val config = folder.resolve("extension.dc")
        config.writeText("[home]\nactions = []\nshortcuts = [\"folder\", \"local\"]\nshowOverview = false\n")
        val layout = PackLayout.read(game, "en_us")
        assertTrue(layout.actions.isEmpty())
        assertFalse(layout.showOverview)
        assertEquals(listOf(PackAction.FOLDER, PackAction.LOCAL), layout.shortcuts.map { it.action })
        config.writeText("[home]\nactions = [\"custom\"]\n[controls.custom]\naction = \"author\"\n")
        assertFailsWith<IllegalArgumentException> { PackLayout.read(game, "en_us") }
    }

    @Test
    fun resourcesAreScopedToThisInstanceAndDoNotExposeConfiguration() {
        folder.resolve("home.html").writeText("<button>Click</button>")
        folder.resolve("guide.js").writeText("console.log(1)")
        folder.resolve("private.dc").writeText("token = 123")
        game.resolve("secret.js").writeText("secret")
        assertNull(extensionFile(game, "../../../secret.js"))
        assertNull(extensionFile(game, "/secret.js"))
        assertNull(extensionFile(game, "C:\\secret.js"))
        if (runCatching { Files.createSymbolicLink(folder.resolve("escape.js"), game.resolve("secret.js")) }.isSuccess) {
            assertNull(extensionFile(game, "escape.js"))
        }
        PackPageServer(PackExtension(game, "Guide", "home.html")).use { server ->
            fun get(resource: String) = URI(server.url + resource).toURL().openConnection() as HttpURLConnection
            assertTrue(get("").inputStream.bufferedReader().use { it.readText() }.contains("sandbox=\"allow-scripts\""))
            val html = get("assets/home.html")
            assertEquals(200, html.responseCode)
            assertTrue(html.getHeaderField("Content-Security-Policy").contains("default-src 'none'"))
            assertEquals(200, get("assets/guide.js").responseCode)
            assertEquals(404, get("assets/private.dc").responseCode)
            assertEquals(404, get("assets/%2e%2e/secret.js").responseCode)
            assertEquals(404, get("api/open").responseCode)
        }
    }
}
