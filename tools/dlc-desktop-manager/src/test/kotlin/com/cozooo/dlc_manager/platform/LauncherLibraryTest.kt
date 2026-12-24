package com.cozooo.dlc_manager.platform

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.isDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LauncherLibraryTest {
    @TempDir
    lateinit var temp: Path

    private val settings get() = temp.resolve("launcher.local.json")
    private val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

    private fun pack(name: String): Path = temp.resolve(name).also {
        it.resolve("mods").createDirectories()
        it.resolve("config").createDirectories()
    }

    @Test
    fun readsLegacySelectionAndPreservesUnrelatedFields() {
        val windows = File.separatorChar == '\\'
        val offline = if (windows) "C:/Nova-test/Offline" else "/nova-test/Offline"
        val id = if (windows) "5cf3fe27906fade5d2f35e1d" else "c7ed2e739cb6ba0f30b79a95"
        val first = pack("One")
        val encoded = JsonPrimitive(first.toString())
        val legacy = """
            {
              "paths": [$encoded, "$offline"],
              "selectedId": "$id",
              "wikiOverrides": {"$id": "https://example.org/old"},
              "noticeAck": {"$id": "never", "other": "read:2"},
              "theme": "light", "themeStyle": "industrial", "backdropMode": "none",
              "language": "en_us", "future": {"nested": [1, false]},
              "downloadProxy": {"enabled": true, "address": "http://127.0.0.1:8888"}
            }
        """.trimIndent()
        settings.writeText("\uFEFF$legacy")
        val library = LauncherLibrary(settings)
        val snapshot = library.read()
        assertEquals(Path.of(offline), snapshot.selected?.path)
        assertFalse(assertNotNull(snapshot.selected).available)
        assertEquals("https://example.org/old", snapshot.selected.wikiUrl)
        assertEquals("light", snapshot.theme)
        assertEquals("industrial", snapshot.themeStyle)
        assertEquals("none", snapshot.backdropMode)
        assertEquals("en_us", snapshot.language)
        assertTrue(snapshot.proxyEnabled)
        assertEquals("http://127.0.0.1:8888", snapshot.proxyAddress)
        assertFalse(snapshot.authorShortcutEnabled)
        assertTrue(snapshot.authorShortcutShowLabel)
        assertFalse(snapshot.originalLayout)
        assertEquals("light", snapshot.activeTheme)

        library.setAuthorShortcut(enabled = true, showLabel = false)
        library.setOriginalLayout(true)
        assertEquals(first, library.remove(Path.of(offline)).selected?.path)
        library.setAppearance("dark", "arcade", "starfall")
        val reopened = LauncherLibrary(settings).read()
        assertTrue(reopened.originalLayout)
        assertEquals("light", reopened.activeTheme)
        assertEquals("dark", reopened.theme)
        assertTrue(reopened.authorShortcutEnabled)
        assertFalse(reopened.authorShortcutShowLabel)
        assertEquals("arcade", reopened.themeStyle)
        assertEquals("starfall", reopened.backdropMode)
        val stored = Json.parseToJsonElement(settings.readText()).jsonObject
        val original = Json.parseToJsonElement(legacy).jsonObject
        assertEquals(original["future"], stored["future"])
        assertEquals(original["downloadProxy"], stored["downloadProxy"])
        assertEquals(JsonPrimitive("read:2"), stored["noticeAck"]?.jsonObject?.get("other"))
        assertNull(stored["noticeAck"]?.jsonObject?.get(id))
    }

    @Test
    fun layoutAndSeparateThemesSurviveRestartWithoutChangingTheSelectedPack() {
        val library = LauncherLibrary(settings)
        val initial = library.select(pack("One"))
        assertEquals("dark", initial.activeTheme)
        library.setOriginalLayout(true)
        val original = LauncherLibrary(settings).read()
        assertEquals(initial.copy(originalLayout = true), original)
        assertEquals("light", original.activeTheme)

        library.setAppearance("light", "industrial", "none")
        library.setAppearance("dark", "industrial", "none", originalLayout = true)
        val customized = LauncherLibrary(settings).read()
        assertEquals("dark", customized.activeTheme)
        assertEquals("light", customized.theme)
        library.setOriginalLayout(false)
        val launcher = LauncherLibrary(settings).read()
        assertEquals(customized.copy(originalLayout = false), launcher)
        assertEquals("light", launcher.activeTheme)
        assertEquals(initial.selected, launcher.selected)
    }

    @Test
    fun invalidLayoutAndThemeFallBackToDefaults() {
        settings.writeText("""{"paths":[],"originalLayout":"true","originalTheme":"invalid"}""")
        assertEquals(LauncherSnapshot(), LauncherLibrary(settings).read())
    }

    @Test
    fun authorShortcutKeepsItsDisplayModeAcrossRestartsAndPackChanges() {
        val library = LauncherLibrary(settings)
        assertEquals(LauncherSnapshot(), library.read())
        val initial = library.select(pack("One"))
        library.setAuthorShortcut(enabled = true, showLabel = true)
        assertEquals(initial.copy(authorShortcutEnabled = true), LauncherLibrary(settings).read())

        library.setAuthorShortcut(enabled = true, showLabel = false)
        val next = library.select(pack("Two"))
        assertTrue(next.authorShortcutEnabled)
        assertFalse(next.authorShortcutShowLabel)

        library.setAuthorShortcut(enabled = false, showLabel = false)
        val disabled = LauncherLibrary(settings).read()
        assertEquals(next.copy(authorShortcutEnabled = false), disabled)
        library.setAuthorShortcut(enabled = true, showLabel = disabled.authorShortcutShowLabel)
        assertEquals(next, LauncherLibrary(settings).read())
    }

    @Test
    fun selectingAndRemovingPreservesPerPackLinksAndNeverDeletesDirectories() {
        val first = pack("One")
        val prism = pack("Prism/.minecraft")
        first.resolve("modrinth.index.json").writeText(
            """{"game":"minecraft","name":"First","dependencies":{"minecraft":"1.20.1"}}""",
        )
        first.resolve("config/dlc_manager").createDirectories().resolve("config.dc")
            .writeText("[modpack]\nmodpackUrl = \"https://example.org/pack\"\n")
        prism.parent.resolve("instance.cfg").writeText("name=Prism instance\n")
        prism.parent.resolve("icon.png").writeBytes(png)
        val library = LauncherLibrary(settings)
        val modrinth = assertNotNull(library.select(first).selected)
        assertEquals("First", modrinth.name)
        assertEquals("1.20.1", modrinth.version)
        assertEquals("https://example.org/pack", modrinth.wikiUrl)
        library.setWiki(first, "https://example.org/custom")
        val chosen = assertNotNull(library.select(prism).selected)
        assertEquals("Prism instance", chosen.name)
        assertEquals(prism.parent.resolve("icon.png").toRealPath(), chosen.icon)
        assertEquals("", chosen.wikiUrl)
        assertEquals(prism, LauncherLibrary(settings).read().selected?.path)
        val reselected = library.select(first.resolve("."))
        assertEquals(2, reselected.packs.size)
        assertEquals("https://example.org/custom", reselected.selected?.wikiUrl)
        assertEquals(modrinth.wikiUrl, library.setWiki(first, "").selected?.wikiUrl)
        assertFailsWith<IllegalArgumentException> { library.setWiki(first, "file:///secret") }
        assertFailsWith<IllegalArgumentException> { library.setWiki(first, "https://user@example.org/") }
        assertEquals(prism, library.remove(first).selected?.path)
        assertNull(library.remove(prism).selected)
        assertTrue(first.resolve("mods").isDirectory())
        assertTrue(prism.resolve("config").isDirectory())
    }

    @Test
    fun ignoresInvalidAndEscapingImagesAndFindsFancyMenuAssets() {
        val root = pack("Starfall")
        temp.resolve("outside.png").writeBytes(png)
        root.resolve("PCL").createDirectories().resolve("Setup.ini")
            .writeText("LogoCustom:True\nLogo:../outside.png\n")
        root.resolve("PCL/Logo.png").writeText("not a PNG")
        val config = root.resolve("config/dlc_manager").createDirectories().resolve("config.dc")
        config.writeText("[ui]\nbackgroundImage = \"../outside.png\"\n")
        root.resolve("config/fancymenu").createDirectories().resolve("options.txt")
            .writeText("B:show_custom_window_icon = 'true';\nS:custom_window_icon_32 = 'custom.png';\n")
        root.resolve("custom.png").writeBytes(png)
        root.resolve("Starfall.json").writeText("""{"id":"Starfall","inheritsFrom":"1.21.1"}""")
        val library = LauncherLibrary(settings)
        val selected = assertNotNull(library.select(root).selected)
        assertTrue(selected.starfall)
        assertEquals("1.21.1", selected.version)
        assertEquals(root.resolve("custom.png").toRealPath(), selected.icon)
        assertNull(selected.background)
        config.writeText("[ui]\nbackgroundImage = \"custom.png\"\n")
        assertEquals(selected.icon, library.read().selected?.background)
    }

    @Test
    fun invalidGameDirectoryAndBrokenSettingsAreNotSaved() {
        val library = LauncherLibrary(settings)
        assertFailsWith<IllegalArgumentException> { library.select(temp) }
        val invalid = """{"paths":"bad value","unknown":true}"""
        settings.writeText(invalid)
        assertFailsWith<IllegalArgumentException> { library.select(pack("One")) }
        assertEquals(invalid, settings.readText())
    }
}
