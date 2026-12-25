package com.cozooo.dlc_manager.platform

import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlatformDesktopTest {
    @Test
    fun normalizeAndEnsureExtensions() {
        assertEquals(
            listOf("dc", "zip"),
            PlatformDesktop.normalizeExtensions(setOf(" .DC ", "zip", "", ".", "dc")),
        )
        assertEquals(
            Path.of("/tmp/example.dc"),
            PlatformDesktop.ensureExtension(Path.of("/tmp/example"), ".DC"),
        )
        assertEquals(
            Path.of("/tmp/example.DC"),
            PlatformDesktop.ensureExtension(Path.of("/tmp/example.DC"), "dc"),
        )
        assertEquals(
            Path.of("/tmp/example"),
            PlatformDesktop.ensureExtension(Path.of("/tmp/example"), null),
        )
        assertEquals("config.dc", PlatformDesktop.suggestedFileNameWithExtension("config", "dc"))
        assertEquals("config.DC", PlatformDesktop.suggestedFileNameWithExtension("config.DC", ".dc"))
        assertEquals("file.zip", PlatformDesktop.suggestedFileNameWithExtension("   ", "zip"))
    }

    @Test
    fun parseDialogOutputHandlesSingleMultiEmptyAndCrlf() {
        assertEquals(emptyList(), PlatformDesktop.parseDialogOutput("", multi = false))
        assertEquals(emptyList(), PlatformDesktop.parseDialogOutput("  \r\n\n ", multi = true))
        assertEquals(
            listOf(Path.of("/tmp/a.dc").toAbsolutePath().normalize()),
            PlatformDesktop.parseDialogOutput("/tmp/a.dc\r\n/tmp/b.dc\r\n", multi = false),
        )
        assertEquals(
            listOf(
                Path.of("/tmp/a.dc").toAbsolutePath().normalize(),
                Path.of("/tmp/b.dc").toAbsolutePath().normalize(),
            ),
            PlatformDesktop.parseDialogOutput("/tmp/a.dc\r\n\n/tmp/b.dc\r\n", multi = true),
        )
    }

    @Test
    fun folderResultsPreserveUnicodePathsAndDistinguishCancellationFromFailure(@TempDir temp: Path) {
        val folder = Files.createDirectories(temp.resolve("游戏目录 1/.minecraft"))
        assertEquals(folder, PlatformDesktop.parseDirectoryOutput("\uFEFF$folder\r\n"))
        assertEquals(folder, PlatformDesktop.parseDirectoryOutput("$folder/\n"))
        assertNull(PlatformDesktop.parseDirectoryOutput("\n"))
        assertFailsWith<IOException> { PlatformDesktop.parseDirectoryOutput("relative/path") }
        assertFailsWith<IOException> { PlatformDesktop.parseDirectoryOutput("$folder\n$temp") }
        assertFailsWith<IOException> { PlatformDesktop.parseDirectoryOutput("$temp/missing") }
        val regular = Files.createFile(temp.resolve("pack.json"))
        assertFailsWith<IOException> { PlatformDesktop.parseDirectoryOutput(regular.toString()) }
    }

    @Test
    fun buildPlatformDialogCommandsAndEnv() {
        val dir = Path.of("/tmp/dlc-test").toAbsolutePath().normalize()
        val mac = PlatformDesktop.buildMacDialogCommand(
            mode = "multi",
            title = "Open DC",
            initialDirectory = dir,
            suggestedName = "pack.dc",
            extensions = listOf("dc", "zip"),
        )
        assertEquals("osascript", mac[0])
        assertEquals("-e", mac[1])
        assertEquals("--", mac[3])
        assertEquals(listOf("multi", "Open DC", dir.toString(), "pack.dc", "dc", "zip"), mac.drop(4))

        val macFolder = PlatformDesktop.buildMacDialogCommand("dir", "游戏目录", dir, null, emptyList())
        assertEquals(listOf("游戏目录", dir.toString()), macFolder.drop(4))

        val env = PlatformDesktop.buildWindowsDialogEnv(
            mode = "save",
            title = "Export",
            initialDirectory = dir,
            suggestedName = "out.dc",
            extensions = listOf("dc"),
        )
        assertEquals(
            mapOf(
                "DLC_DIALOG_MODE" to "save",
                "DLC_DIALOG_TITLE" to "Export",
                "DLC_DIALOG_DIR" to dir.toString(),
                "DLC_DIALOG_NAME" to "out.dc",
                "DLC_DIALOG_EXTS" to "dc",
            ),
            env,
        )

        val zenity = PlatformDesktop.buildZenityCommand(
            mode = "save",
            title = "Save",
            initialDirectory = dir,
            suggestedName = "out.dc",
            extensions = listOf("dc"),
        )
        assertTrue(zenity.contains("--save"))
        assertTrue(zenity.contains("--confirm-overwrite"))
        assertTrue(zenity.contains("--filename=${dir.resolve("out.dc")}"))
        assertTrue(zenity.contains("--file-filter=Supported Files | *.dc"))

        val zenityDir = PlatformDesktop.buildZenityCommand(
            mode = "dir",
            title = "Pick dir",
            initialDirectory = dir,
            suggestedName = null,
            extensions = listOf("dc"),
        )
        assertTrue(zenityDir.contains("--directory"))
        assertTrue(zenityDir.contains("--filename=$dir/"))
        assertFalse(zenityDir.any { it.startsWith("--file-filter=") })

        val kdialogMulti = PlatformDesktop.buildKdialogCommand(
            mode = "multi",
            title = "Open",
            initialDirectory = dir,
            suggestedName = null,
            extensions = listOf("dc", "zip"),
        )
        assertEquals(
            listOf("kdialog", "--getopenfilename", "--multiple", "--separate-output", dir.toString(), "*.dc *.zip", "--title", "Open"),
            kdialogMulti,
        )
    }

    @Test
    fun macDialogScriptCompilesOnMacOs() {
        if (PlatformDesktop.currentOs != DesktopOs.MACOS) return
        compileScript(PlatformDesktop.macFolderAppleScript)
        compileScript(PlatformDesktop.macDialogAppleScript)
    }

    private fun compileScript(script: String) {
        val temp = Files.createTempFile("dlc-dialog-test-", ".scpt")
        try {
            val process = ProcessBuilder(
                "osacompile",
                "-o",
                temp.toAbsolutePath().toString(),
                "-e",
                script,
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(0, process.waitFor(), "osacompile failed: $output")
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
