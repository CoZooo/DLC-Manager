package com.cozooo.dlc_manager.client

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcString
import com.cozooo.dlc_manager.client.remote.DlcRemoteMarker
import com.cozooo.dlc_manager.core.DlcConfig
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.readBytes
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DlcMarkerStateTest {
    @TempDir
    lateinit var temp: Path

    private val originalPack = DlcConfig.getModpack()

    @BeforeTest
    fun usePathKeys() = DlcConfig.setModpack("")

    @AfterTest
    fun restorePack() = DlcConfig.setModpack(originalPack)

    @Test
    fun firstRunKeepsOneDoubleQuotedEntryPerDistinctPath() {
        val store = temp.resolve("first-run.dc")
        val roots = listOf("111", "222", "路径 #1", "a=b", "[preview]").map(temp::resolve)
        for (root in roots + listOf(roots.first())) assertTrue(DlcFirstRunStore.markShown(root, store))

        val lines = store.readLines()
        assertEquals(roots.size + 1, lines.size)
        assertEquals("[shown]", lines.first())
        assertTrue(lines.drop(1).all { it.startsWith('"') && it.endsWith('"') })
        assertEquals(roots.map { "path:$it" }, DcDocuments.read(store).entryNames("shown").toList())
        for (root in roots) assertTrue(DlcFirstRunStore.wasShown(root, store))
    }

    @Test
    fun remotePartsSurviveCommentsAndSelectiveRemoval() {
        val store = temp.resolve("remote-skip.dc")
        val root = temp.resolve("pack")
        val original = "[skipped] # parts\r\n\"path:/example#dlc\"\r\nfuture = true\r\n[extra]\r\ncustom = 1 # keep\r\n"
        store.writeText(original)
        DlcRemoteMarker.writePartMarker(root, "dlc", store)
        DlcRemoteMarker.writePartMarker(root, "dlcpack", store)
        assertEquals(3, DcDocuments.read(store).entryNames("skipped").size)
        assertTrue(store.readText().contains("#dlcpack\"\r\n"))
        DlcRemoteMarker.clearPartMarker(root, "dlc", store)
        assertFalse(DlcRemoteMarker.hasPartMarker(root, "dlc", store))
        assertTrue(DlcRemoteMarker.hasPartMarker(root, "dlcpack", store))
        DlcRemoteMarker.clearAllPartMarkers(root, store)
        assertEquals(original, store.readText())
    }

    @Test
    fun ignoreAndCleanRecoverTheSameEntriesButOnlyCleanWritesBack() {
        val path = temp.resolve("markers.dc")
        val before = "\uFEFF# note\r\n[shown]\r\n\"path:/a\"\r\n"
        val after = "\"path:/b\"\r\n[extra]\r\nvalue = 1\r\n"
        val bytes = (before + "\"broken\r\n").encodeToByteArray() + 0xff.toByte() + ("\r\n" + after).encodeToByteArray()
        path.writeBytes(bytes)

        val ignored = DcDocuments.readIgnoringInvalidEntries(path, "shown")
        assertEquals(setOf("path:/a", "path:/b"), ignored.entryNames("shown"))
        assertContentEquals(bytes, path.readBytes())
        val cleaned = DcDocuments.readAndCleanInvalidEntries(path, "shown")
        assertEquals(ignored.toObject(), cleaned.toObject())
        assertEquals(before + after, path.readText())
    }

    @Test
    fun firstRunRepairsOnlyBrokenLinesAndObsoleteFields() {
        val store = temp.resolve("first-run.dc")
        val first = temp.resolve("a")
        val last = temp.resolve("b")
        val firstEntry = DcDocuments.writeValue(DcString.of("path:$first"))
        val lastEntry = DcDocuments.writeValue(DcString.of("path:$last"))
        val prefix = "# note\r\nfuture = 42\r\n[shown]\r\n$firstEntry\r\n"
        val extra = "[extra]\r\nitems = [\r\n 1, 2\r\n]\r\n"
        val suffix = "$lastEntry\r\n$extra"
        val broken = "shown = ['path:/old']\r\n" + prefix +
            "\"unterminated\r\n$firstEntry\r\n[broken\r\n" + suffix
        store.writeText(broken)

        assertTrue(DlcFirstRunStore.wasShown(first, store))
        assertEquals(prefix + suffix, store.readText())
        assertTrue(DlcFirstRunStore.wasShown(last, store))
        assertTrue(DlcFirstRunStore.markShown(temp.resolve("c"), store))
        assertTrue(store.readText().endsWith(extra))
        assertTrue(store.readLines().drop(3).take(3).all { it.startsWith('"') && it.endsWith('"') })
        assertEquals(listOf(first, last, temp.resolve("c")).map { "path:$it" }, DcDocuments.read(store).entryNames("shown").toList())
    }

    @Test
    fun bothStoresDiscardUnquotedAndSingleQuotedLinesRatherThanImportingThem() {
        val first = temp.resolve("first-run.dc")
        val remote = temp.resolve("remote-skip.dc")
        val root = temp.resolve("pack")
        first.writeText("[shown]\npath:$root\n'path:/other'\n\"path:/valid\"\n")
        remote.writeText("[skipped]\npath:/other\n'path:$root#dlc'\n\"path:/valid#dlc\"\n")
        assertFalse(DlcFirstRunStore.wasShown(root, first))
        assertFalse(DlcRemoteMarker.hasPartMarker(root, "dlc", remote))
        assertEquals("[shown]\n\"path:/valid\"\n", first.readText())
        assertEquals("[skipped]\n\"path:/valid#dlc\"\n", remote.readText())
    }

    @Test
    fun remoteSkipRepairsBadBytesAndKeepsBothValidParts() {
        val store = temp.resolve("remote-skip.dc")
        val root = temp.resolve("pack")
        DlcRemoteMarker.writePartMarker(root, "dlc", store)
        val first = store.readText()
        DlcRemoteMarker.writePartMarker(root, "dlcpack", store)
        val original = store.readText()
        val last = original.removePrefix(first)
        assertEquals("[skipped]", first.lineSequence().first())
        val start = "skipped = ['old']\n" + first
        store.writeBytes(start.encodeToByteArray() + 0xff.toByte() + "\n\"bad\n$last".encodeToByteArray())

        assertTrue(DlcRemoteMarker.hasPartMarker(root, "dlcpack", store))
        assertEquals(original, store.readText())
        assertTrue(DlcRemoteMarker.hasPartMarker(root, "dlc", store))
    }

    @Test
    fun obsoleteArrayIsNotImportedAndUnrelatedDataStaysWhenSectionIsMissing() {
        val store = temp.resolve("first-run.dc")
        val root = temp.resolve("a")
        val extra = "# keep\n[future]\noption = true\n"
        store.writeText("shown = ['path:$root']\n$extra")
        assertFalse(DlcFirstRunStore.wasShown(root, store))
        assertEquals(extra, store.readText())
        assertTrue(DlcFirstRunStore.markShown(root, store))
        assertTrue(store.readText().startsWith("$extra[shown]\n\""))
        assertEquals(setOf("path:$root"), DcDocuments.read(store).entryNames("shown"))
    }

    @Test
    fun failedReadsDoNotRemoveDirectoriesOrTheirContents() {
        val store = temp.resolve("first-run.dc").createDirectory()
        val sibling = store.resolve("keep.dc")
        sibling.writeText("custom = true")
        assertFalse(DlcFirstRunStore.wasShown(temp, store))
        assertFalse(DlcFirstRunStore.markShown(temp, store))
        assertEquals("custom = true", sibling.readText())
    }
}
