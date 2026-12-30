package com.cozooo.dlc_manager.author.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InstallRehearsalTest {
    @Test
    fun checksSingleVersionAndDesktopAssetsInASeparateProcess(@TempDir temp: Path) {
        val game = Files.createDirectory(temp.resolve("baseline"))
        val settings = Files.createDirectories(game.resolve("config")).resolve("settings.txt")
        Files.writeString(settings, "keep this setting")
        val archive = archive(temp, """
            [version]
            version = "2.0.0"
            version_new = "2.1.0"
            platform = "client"

            [file]
              [add]
                "config/settings.txt":
                  target = "config/settings.txt"
                  override = false
                "config/dlc_manager/desktop/index.html":
                  target = "config/dlc_manager/desktop/index.html"
                  override = true
        """, "config/settings.txt" to "default", "config/dlc_manager/desktop/index.html" to "<p>引导</p>")

        val originalProvider = DlcPlatformServices.get()
        assertEquals("passed", InstallRehearsal.run(game, archive) {})
        assertSame(originalProvider, DlcPlatformServices.get())
        val result = installedGame(temp)
        assertEquals("keep this setting", Files.readString(result.resolve("config/settings.txt")))
        assertEquals("<p>引导</p>", Files.readString(result.resolve("config/dlc_manager/desktop/index.html")))
        assertEquals(PackVersion("2.1.0"), readVersion(result))
    }

    @Test
    fun serverRehearsalVerifiesModpackVersionAndDeletion(@TempDir temp: Path) {
        val game = Files.createDirectory(temp.resolve("baseline"))
        Files.writeString(Files.createDirectories(game.resolve("mods")).resolve("old.jar"), "old")
        val archive = archive(temp, """
            [version]
            platform = "server"
            version = "2.0"
            version_new = "2.1"

            [file]
              [del]
                "mods/old.jar"
        """)
        assertEquals("passed", InstallRehearsal.run(game, archive) {})
        val result = installedGame(temp)
        assertFalse(Files.exists(result.resolve("mods/old.jar")))
        assertEquals(PackVersion("2.1"), readVersion(result))
        val installed = DcDocuments.read(result.resolve("config/dlc_manager/version.dc")).root()
        assertFalse(installed.has("base"))
        assertFalse(installed.has("dlc"))
    }

    @Test
    fun rejectsDlcOnlyChangesBeforeMovingTheBaseline(@TempDir temp: Path) {
        val game = Files.createDirectory(temp.resolve("baseline"))
        val archive = archive(temp, """
            [version]
            version = "2.0"
            dlc = "1.0"
            dlc_new = "1.1"
        """)
        assertFailsWith<IllegalArgumentException> { InstallRehearsal.run(game, archive) {} }
        assertTrue(Files.isDirectory(game))
    }

    @Test
    fun missingPayloadIsRejectedBeforeRehearsal(@TempDir temp: Path) {
        val game = Files.createDirectory(temp.resolve("baseline"))
        val archive = archive(temp, """
            [version]
            version = "1"
            version_new = "2"
            [file.add]
            "mods/missing.jar" = {target = "mods/missing.jar"}
        """)
        assertFailsWith<IllegalArgumentException> { InstallRehearsal.run(game, archive) {} }
        assertTrue(Files.isDirectory(game))
    }

    @Test
    fun missingDeleteTargetFailsTheRealInstallerCheck(@TempDir temp: Path) {
        val game = Files.createDirectory(temp.resolve("baseline"))
        val archive = archive(temp, """
            [version]
            version = "1"
            version_new = "2"
            [file.del]
            "mods/missing.jar"
        """)
        val error = assertFailsWith<IOException> { InstallRehearsal.run(game, archive) {} }
        assertTrue(error.message.orEmpty().contains("mods/missing.jar"), error.message)
    }

    @Test
    fun managerUpdateIsReportedAsExternalWithoutStartingTheInstaller(@TempDir temp: Path) {
        val game = Files.createDirectory(temp.resolve("baseline"))
        val archive = archive(temp, """
            UpdateDLCM = true
            [version]
            version = "1"
            version_new = "2"
        """)
        assertEquals("external", InstallRehearsal.run(game, archive) {})
        assertTrue(Files.isDirectory(game))
    }

    private fun installedGame(temp: Path): Path = Files.list(temp).use { children ->
        children.filter { Files.isDirectory(it) }.toList().single().resolve("game")
    }

    private fun readVersion(game: Path) =
        UpdateManifestWriter.readVersion(Files.readString(game.resolve("config/dlc_manager/version.dc")))

    private fun archive(temp: Path, manifest: String, vararg files: Pair<String, String>): Path {
        val archive = temp.resolve("test.zip")
        ZipOutputStream(Files.newOutputStream(archive)).use { zip ->
            for ((name, content) in listOf("update.dc" to manifest.trimIndent()) + files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return archive
    }
}
