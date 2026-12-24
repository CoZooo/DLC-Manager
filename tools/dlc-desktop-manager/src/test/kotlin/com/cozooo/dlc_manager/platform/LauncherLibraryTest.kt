package com.cozooo.dlc_manager.platform

import com.cozooo.dclanguage.DcArray
import com.cozooo.dlc_manager.core.DlcUserPaths
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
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

    private val settingsFile get() = temp.resolve("desktop.dc")
    private val settings get() = DesktopConfig(settingsFile)
    private val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

    private fun savePaths(paths: List<Path>, selected: Path? = null) {
        settings.update {
            set("library", "directories", DcArray.ofStrings(paths.map(Path::toString)))
            if (selected != null) set("library", "selected", selected.toString())
        }
    }

    private fun pack(name: String): Path = temp.resolve(name).also {
        it.resolve("mods").createDirectories()
        it.resolve("config").createDirectories()
    }

    @Test
    fun remembersOfflineSelectionAndPreservesOtherSettingsOnRemoval() {
        val first = pack("One")
        val offline = temp.resolve("Unavailable")
        savePaths(listOf(first, offline), offline)
        settings.setLanguage("zh_cn")
        val library = LauncherLibrary(settings)
        val selected = assertNotNull(library.read().selected)
        assertEquals(offline, selected.path)
        assertFalse(selected.available)
        library.remove(offline)

        val reopened = LauncherLibrary(settings).read()
        assertEquals(first, reopened.packs.single().path)
        assertEquals(first, reopened.selected?.path)
        assertEquals("zh_cn", settings.language())
    }

    @Test
    fun roundTripsLongListsOfDirectories() {
        val paths = List(96) { temp.resolve("Directory-$it-" + "x".repeat(80)) }
        savePaths(paths)
        val selected = pack("Active")
        LauncherLibrary(settings).select(selected)
        val reopened = LauncherLibrary(settings).read()
        assertEquals(paths + listOf(selected), reopened.packs.map { it.path })
        assertEquals(selected, reopened.selected?.path)
    }

    @Test
    fun normalizesDuplicateEntriesBeforeRemovingTheSelectedPack() {
        val first = pack("First")
        val second = pack("Second")
        savePaths(listOf(first, first.resolve("."), second), first)
        val library = LauncherLibrary(settings)
        assertEquals(listOf(first, second), library.read().packs.map { it.path })
        library.remove(first)
        val reopened = LauncherLibrary(settings).read()
        assertEquals(second, reopened.packs.single().path)
        assertEquals(second, reopened.selected?.path)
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
        assertEquals("industrial", launcher.themeStyle)
        assertEquals("none", launcher.backdropMode)
        assertEquals(initial.selected, launcher.selected)
    }

    @Test
    fun authorShortcutPersistsAcrossRestartsAndPackChanges() {
        val library = LauncherLibrary(settings)
        assertEquals(LauncherSnapshot(), library.read())
        val initial = library.select(pack("One"))
        library.setAuthorShortcut(enabled = true)
        assertEquals(initial.copy(authorShortcutEnabled = true), LauncherLibrary(settings).read())

        val next = library.select(pack("Two"))
        assertTrue(next.authorShortcutEnabled)

        library.setAuthorShortcut(enabled = false)
        val disabled = LauncherLibrary(settings).read()
        assertEquals(next.copy(authorShortcutEnabled = false), disabled)
        library.setAuthorShortcut(enabled = true)
        assertEquals(next, LauncherLibrary(settings).read())
    }

    @Test
    fun selectingAndRemovingRereadsPackMetadataAndNeverDeletesDirectories() {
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
        assertFalse(settingsFile.readText().contains("https://example.org/pack"))
        val chosen = assertNotNull(library.select(prism).selected)
        assertEquals("Prism instance", chosen.name)
        assertEquals(prism.parent.resolve("icon.png").toRealPath(), chosen.icon)
        assertEquals("", chosen.wikiUrl)
        assertEquals(prism, LauncherLibrary(settings).read().selected?.path)
        val reselected = library.select(first.resolve("."))
        assertEquals(2, reselected.packs.size)
        assertEquals(modrinth.wikiUrl, reselected.selected?.wikiUrl)
        assertEquals(prism, library.remove(first).selected?.path)
        assertNull(library.remove(prism).selected)
        assertTrue(first.resolve("mods").isDirectory())
        assertTrue(prism.resolve("config").isDirectory())
        assertEquals("name=Prism instance\n", prism.parent.resolve("instance.cfg").readText())
        assertEquals("https://example.org/pack", library.select(first).selected?.wikiUrl)
    }

    @Test
    fun ignoresInvalidAndEscapingImagesAndFindsFancyMenuAssets() {
        val root = pack("Example")
        temp.resolve("outside.png").writeBytes(png)
        root.resolve("PCL").createDirectories().resolve("Setup.ini")
            .writeText("LogoCustom:True\nLogo:../outside.png\n")
        root.resolve("PCL/Logo.png").writeText("not a PNG")
        val config = root.resolve("config/dlc_manager").createDirectories().resolve("config.dc")
        config.writeText("[ui]\nbackgroundImage = \"../outside.png\"\n")
        root.resolve("config/fancymenu").createDirectories().resolve("options.txt")
            .writeText("B:show_custom_window_icon = 'true';\nS:custom_window_icon_32 = 'custom.png';\n")
        root.resolve("custom.png").writeBytes(png)
        root.resolve("Example.json").writeText("""{"id":"Example","inheritsFrom":"1.21.1"}""")
        val library = LauncherLibrary(settings)
        val selected = assertNotNull(library.select(root).selected)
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
        assertFalse(settingsFile.exists())
        savePaths(listOf(Path.of("relative")))
        val previous = settingsFile.readText()
        assertFailsWith<IllegalArgumentException> { library.select(pack("One")) }
        assertEquals(previous, settingsFile.readText())
    }

    @Test
    fun encyclopediaOnlyComesFromTheModpackSectionOfTheSelectedInstance() {
        val game = pack("Active")
        val config = game.resolve("config/dlc_manager").createDirectories().resolve("config.dc")
        val library = LauncherLibrary(settings)
        library.select(game)
        for (bad in listOf("file:///secret", "https://user@example.org/", "http:///path", "")) {
            config.writeText("[ui]\nmodpackUrl = \"https://example.org/ui\"\n[modpack]\nmodpackUrl = \"$bad\"\n")
            assertEquals("", library.read().selected?.wikiUrl)
        }
        config.writeText("[ui]\nmodpackUrl = \"https://example.org/ui\"\n")
        assertEquals("", library.read().selected?.wikiUrl)
        config.writeText("[modpack]\nmodpackUrl = \"https://example.org/new\"\n")
        assertEquals("https://example.org/new", library.read().selected?.wikiUrl)
    }

    @Test
    fun importingAVersionsFolderAddsInstancesOnceAndKeepsTheCurrentGame() {
        val current = pack("Existing")
        val first = pack("versions/Alpha")
        val second = pack("versions/Beta")
        second.resolve("instance.json").writeText("""{"name":"XMCL pack","runtime":{"minecraft":"1.20.1"}}""")
        first.resolve("Alpha.json").writeText("""{"id":"Alpha","inheritsFrom":"1.21.1"}""")
        temp.resolve("versions/Empty/config").createDirectories()
        pack("versions/Archive/Hidden")
        val outside = pack("Outside")
        runCatching { java.nio.file.Files.createSymbolicLink(first.parent.resolve("Link"), outside) }
        savePaths(listOf(current, first), current)
        val library = LauncherLibrary(settings)
        val imported = library.importDirectory(first.parent)
        assertTrue(imported.isContainer)
        assertEquals(listOf(first, second), imported.instances)
        assertEquals(listOf(current, first, second), imported.snapshot.packs.map { it.path })
        assertEquals(current, imported.snapshot.selected?.path)
        assertEquals("1.21.1", imported.snapshot.packs[1].version)
        assertEquals("XMCL pack", imported.snapshot.packs[2].name)
        assertEquals(imported, library.importDirectory(first.parent.resolve(".")))
        assertEquals(imported.snapshot, LauncherLibrary(settings).read())
    }

    @Test
    fun explicitImportSelectsOneGameOrTheFirstNewInstanceWhenTheCurrentOneIsUnavailable() {
        val missing = temp.resolve("Missing")
        savePaths(listOf(missing), missing)
        val first = pack("My Games/Alpha/.minecraft")
        val second = pack("My Games/Beta/minecraft")
        first.parent.resolve("instance.cfg").writeText("name=Alpha\n")
        second.parent.resolve("mmc-pack.json").writeText("""{"components":[]}""")
        val library = LauncherLibrary(settings)
        val imported = library.importDirectory(first.parent.parent)
        assertEquals(listOf(missing, first, second), imported.snapshot.packs.map { it.path })
        assertEquals(first, imported.snapshot.selected?.path)
        val prism = library.importDirectory(second.parent)
        assertFalse(prism.isContainer)
        assertEquals(listOf(second), prism.instances)
        assertEquals(second, prism.snapshot.selected?.path)
        val third = pack("Other/Third")
        pack("Other/Fourth")
        val selected = library.importDirectory(third)
        assertFalse(selected.isContainer)
        assertEquals(third, selected.snapshot.selected?.path)
        assertEquals(listOf(missing, first, second, third), selected.snapshot.packs.map { it.path })
    }

    @Test
    fun cannotImportEmptyOrOversizedCollectionsAndNeverPartiallyWritesThem() {
        val library = LauncherLibrary(settings)
        val empty = temp.resolve("Empty").createDirectories()
        assertFailsWith<NoGameInstancesException> { library.importDirectory(empty) }
        assertFalse(settingsFile.exists())
        val existing = List(127) { temp.resolve("Existing-$it") }
        savePaths(existing, existing.first())
        val previous = settingsFile.readText()
        pack("versions/One")
        pack("versions/Two")
        assertFailsWith<LauncherLibraryFullException> { library.importDirectory(temp.resolve("versions")) }
        assertEquals(previous, settingsFile.readText())
    }

    @Test
    fun gameLaunchSelectsXmclAndPersistsNeighboringInstancesWithoutChangingTheirFiles() {
        val library = LauncherLibrary(settings)
        val old = pack("Other")
        val game = pack("XMCL/instances/Active")
        val second = pack("XMCL/instances/Other")
        val metadata = """{"name":"Custom","runtime":{"minecraft":"1.21.1"},"icon":"art/icon.png"}"""
        game.resolve("instance.json").writeText(metadata)
        game.resolve("art").createDirectories().resolve("icon.png").writeBytes(png)
        second.resolve("instance.json").writeText("""{"name":"Neighbor","runtime":{"minecraft":"1.20.1"}}""")
        temp.resolve("XMCL/instances/Not a pack/config").createDirectories()
        library.select(old)
        assertEquals(2, library.select(game).packs.size)
        library.select(old)
        val current = assertNotNull(library.selectGameInstance(game).selected)
        assertEquals(game, current.path)
        assertEquals("Custom", current.name)
        assertEquals("1.21.1", current.version)
        assertEquals(game.resolve("art/icon.png").toRealPath(), current.icon)
        val reopened = LauncherLibrary(settings).read()
        assertEquals(current, reopened.selected)
        assertEquals(listOf(old, game, second), reopened.packs.map { it.path })
        assertEquals("Neighbor", reopened.packs.last().name)
        assertEquals(reopened, library.selectGameInstance(game))
        assertEquals(metadata, game.resolve("instance.json").readText())
    }

    @Test
    fun recognizesBothPrismGameFolderNamesAndUsesTheMinecraftComponent() {
        val active = pack("Prism/instances/Active/minecraft")
        val neighbor = pack("Prism/instances/Other/.minecraft")
        active.parent.resolve("instance.cfg").writeText("name=Prism\n")
        active.parent.resolve("mmc-pack.json").writeText(
            """{"components":[{"uid":"net.minecraftforge","version":"47.2"},{"uid":"net.minecraft","version":"1.20.1"}]}""",
        )
        neighbor.parent.resolve("instance.cfg").writeText("name=Other\n")
        val library = LauncherLibrary(settings)
        val result = library.selectGameInstance(active)
        assertEquals("1.20.1", result.selected?.version)
        assertEquals("Prism", result.selected?.name)
        assertEquals(listOf(active, neighbor), library.read().packs.map { it.path })
        assertEquals(neighbor, library.selectGameInstance(neighbor).selected?.path)
        assertEquals(2, library.read().packs.size)
    }

    @Test
    fun discoversPeersOutsideNamedContainersOnlyWhenThereIsLauncherEvidence() {
        val game = pack("Custom/Current")
        val unrelated = pack("Custom/Unrelated")
        val neighbor = pack("Custom/Other")
        neighbor.resolve("profile.json").writeText(
            """{"metadata":{"name":"Other profile","game_version":"1.19.2","icon":"../Unrelated/icon.png"}}""",
        )
        unrelated.resolve("icon.png").writeBytes(png)
        val library = LauncherLibrary(settings)
        assertEquals(game, library.selectGameInstance(game).packs.single().path)
        game.resolve("profile.json").writeText("""{"metadata":{"name":"Active","game_version":"1.19.2"}}""")
        val snapshot = library.selectGameInstance(game)
        assertEquals(listOf(game, neighbor), snapshot.packs.map { it.path })
        assertEquals("Other profile", snapshot.packs.last().name)
        assertEquals("1.19.2", snapshot.packs.last().version)
        assertNull(snapshot.packs.last().icon)
    }

    @Test
    fun discoveryNeverFollowsLinksOrScansDescendants() {
        val current = pack("versions/One")
        val sibling = pack("versions/Two")
        val outside = pack("Outside")
        pack("versions/Nested/Child")
        runCatching { java.nio.file.Files.createSymbolicLink(current.parent.resolve("Link"), outside) }
        val snapshot = LauncherLibrary(settings).selectGameInstance(current)
        assertEquals(listOf(current, sibling), snapshot.packs.map { it.path })
    }

    @Test
    fun desktopLockUsesTheManagerStateDirectory() {
        val previous = System.setProperty("dlc_manager.user.dir", temp.toString())
        try {
            assertNotNull(SingleInstance.acquireOrForward(null)).use {
                assertTrue(DlcUserPaths.stateFile("desktop.lock").isRegularFile())
                assertNull(SingleInstance.acquireOrForward(null))
            }
            assertNotNull(SingleInstance.acquireOrForward(null)).close()
        } finally {
            if (previous == null) System.clearProperty("dlc_manager.user.dir")
            else System.setProperty("dlc_manager.user.dir", previous)
        }
    }
}
