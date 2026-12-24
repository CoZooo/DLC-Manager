package com.cozooo.dlc_manager.app

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.outputStream
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LauncherOverviewTest {
    @TempDir
    lateinit var game: Path

    @Test
    fun previewReadsLegacyFilesWithoutActivatingOrMigratingAnInstance() {
        val config = game.resolve("config/dlc_manager").createDirectories()
        config.resolve("config.dc").writeText("[paths]\ndlcRoot = \"Extras,Shared\"\n")
        val info = game.resolve("Extras/info").createDirectories()
        val legacy = "[Title]\nen_us = \"Welcome\"\n[Contents]\nen_us = \"Hello\"\n"
        info.resolve("notice.dc").writeText(legacy)
        info.resolve("version.dc").writeText("base = \"1.2\"\ndlc = \"4\"\n")
        config.resolve("state.dc").writeText("[DLC]\n\"mod:Extras|a.jar\" = { enabled = true }\n")
        val links = game.resolve("Shared/remote/redirect").createDirectories()
        links.resolve("one.dc").writeText(
            "RedirectUrl = \"https://example.org/event\"\navailable = [\"zh_cn\"]\n[DisplayName]\nen_us = \"Event\"\n",
        )
        links.resolve("invalid.dc").writeText("RedirectUrl = \"file:///secret\"\n")
        val result = readLauncherOverview(game, "zh_cn")
        assertEquals("1.2", result.version)
        assertEquals("4", result.dlcVersion)
        assertEquals(1, result.enabled)
        assertEquals("Event", result.events.single().title)
        assertEquals("Hello", result.notice?.detail)
        assertEquals(legacy, info.resolve("notice.dc").readText())
        assertFalse(config.resolve("notice.dc").exists())
        assertFalse(config.resolve("version.dc").exists())
        assertFalse(game.resolve("Extras/tmp").exists())
        assertFalse(game.resolve("Shared/preset").exists())

        config.resolve("notice.dc").writeText("isNoticeEnabled = false\n")
        val next = readLauncherOverview(game, "en_us")
        assertNull(next.notice)
        assertTrue(next.events.isEmpty())
    }

    @Test
    fun previewIgnoresMalformedHiddenAndOversizedUpdates() {
        val dir = game.resolve("DLC/update").createDirectories()
        fun archive(name: String, text: String) {
            ZipOutputStream(dir.resolve(name).outputStream()).use {
                it.putNextEntry(ZipEntry("folder/update.dc"))
                it.write(text.toByteArray())
            }
        }
        val manifest = "[version]\nversion = \"1\"\ndlc = \"a\"\ndlc_new = \"b\"\n[changelog]\nen_us = \"Test\"\n"
        archive("valid.zip", manifest)
        archive("hidden.zip", "hidden = true\n" + manifest)
        archive("huge.zip", manifest + " ".repeat(600_000))
        dir.resolve("incomplete.zip").writeText("not a zip")
        val result = readLauncherOverview(game, "en_us")
        assertEquals("Test", result.updates.single().detail)
    }
}
