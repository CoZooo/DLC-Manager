package com.cozooo.dlc_manager.author.update

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.*
import kotlin.test.*

class AuthorDirectoryTest {
    @TempDir lateinit var temp: Path
    private val root get() = temp.resolve("source").createDirectories()
    private val workspace get() = AuthorWorkspace(temp.resolve("state"))
    private val project by lazy { workspace.create("test", root, temp.resolve("out")) }
    private val directory by lazy { AuthorDirectory(project, workspace) }

    @Test
    fun selectionArchivesOnlyReviewedFilesAndUndoRejectsInterveningChanges() {
        val mods = root.resolve("mods").createDirectories()
        val a = mods.resolve("a.jar").apply { writeText("one") }
        val b = mods.resolve("b.jar").apply { writeText("two") }
        val review = directory.archive(setOf("mods"))
        assertEquals(2, review.changes.size)
        directory.apply(review, setOf("mods/a.jar"))
        assertFalse(a.exists())
        assertEquals("two", b.readText())
        val undo = directory.undo(directory.operations().single())
        a.writeText("manual")
        assertFails { directory.apply(undo, setOf("mods/a.jar")) }
        assertEquals("manual", a.readText())
        a.deleteExisting()
        directory.apply(undo, setOf("mods/a.jar"))
        assertEquals("one", a.readText())
        assertTrue(workspace.scan(project).changes.isEmpty())
    }

    @Test
    fun importUsesReviewedBytesAndRecordsOverwriteForRecovery() {
        directory.mkdir("", "config")
        val incoming = temp.resolve("file.txt").apply { writeText("incoming") }
        val current = root.resolve("config/file.txt").apply { writeText("existing") }
        val review = directory.importFiles("config", listOf(incoming))
        assertNotNull(review.changes.single().before)
        incoming.writeText("unreviewed")
        directory.apply(review, setOf("config/file.txt"))
        assertEquals("incoming", current.readText())
        val undo = directory.undo(directory.operations().single())
        directory.apply(undo, setOf("config/file.txt"))
        assertEquals("existing", current.readText())
    }

    @Test
    fun hardLinksStayOutOfDirectoryActionsEvenWhenAddedAfterReview() {
        val ordinary = root.resolve("resource.dat").apply { writeText("local") }
        val review = directory.archive(setOf("resource.dat"))
        val linked = Files.createLink(temp.resolve("external"), ordinary)
        assertFails { directory.apply(review, setOf("resource.dat")) }
        assertFails { directory.archive(setOf("resource.dat")) }
        assertFails { directory.importFiles("", listOf(linked)) }
        assertFalse(directory.list("").any { it.path == "resource.dat" })
        assertTrue(Files.isSameFile(linked, ordinary))
        assertEquals("local", linked.readText())
    }

    @Test
    fun rejectsTraversalAndLinkedParentsEvenAfterTheReview() {
        assertFails { directory.mkdir("", "..") }
        assertFails { directory.archive(setOf("../state")) }
        assertFails { directory.importFiles("", listOf(temp.resolve("version.dc").apply { writeText("unexpected") })) }
        val outside = temp.resolve("outside").createDirectories()
        val target = root.resolve("folder").createDirectories()
        val file = target.resolve("item").apply { writeText("content") }
        val review = directory.archive(setOf("folder"))
        Files.move(file, outside.resolve("item"))
        Files.move(target, root.resolve("other"))
        runCatching { Files.createSymbolicLink(target, outside) }.getOrElse { return }
        assertFails { directory.apply(review, setOf("folder/item")) }
        assertEquals("content", outside.resolve("item").readText())
    }

    @Test
    fun choosingAnOlderReleaseDoesNotChangeSourceUnlessRestoreIsApproved() {
        val p = project
        val file = root.resolve("one.txt").apply { writeText("one") }
        fun publish(project: AuthorProject, version: String) = workspace.publish(
            workspace.review(workspace.scan(project), ReleaseOptions(PackVersion(version), rehearse = false), emptySet()),
        )
        val first = publish(p, "2")
        file.writeText("two")
        val second = publish(first, "3")
        val original = first.releases.single()
        val preview = workspace.historical(second, original)
        assertTrue(preview.historical)
        assertEquals("two", file.readText())
        val service = AuthorDirectory(second, workspace)
        val restore = service.restore(original, setOf("one.txt"))
        assertEquals("two", file.readText())
        service.apply(restore, setOf("one.txt"))
        assertEquals("one", file.readText())
    }
}
