package com.cozooo.dlc_manager.author.update

import com.cozooo.dclanguage.DcDocuments
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AuthorBackupTest {
    @Test
    fun restoresAnEmptyBaselineBeforeTheFirstRelease(@TempDir temp: Path) {
        val root = temp.toRealPath()
        val source = Files.createDirectory(root.resolve("source"))
        val ws = AuthorWorkspace(root.resolve("projects"))
        val project = ws.create("Empty", source, root.resolve("output"))
        val backup = AuthorBackup(ws)
        val archive = root.resolve("empty.zip")
        backup.export(project, archive)
        val restored = backup.restore(archive, source, project.output)
        assertEquals(project.baseline, restored.baseline)
        assertTrue(ws.baselineFiles(restored).isEmpty())
        assertTrue(restored.releases.isEmpty())
    }

    @Test
    fun restoresNewIdentityAndVerifiesHistoryWithoutOverwritingTheSource(@TempDir temp: Path) {
        val root = temp.toRealPath()
        val source = Files.createDirectory(root.resolve("source"))
        val file = Files.writeString(source.resolve("demo.txt"), "first")
        val ws = AuthorWorkspace(root.resolve("projects"))
        val project = ws.create("Demo", source, root.resolve("output"))
        Files.writeString(file, "published")
        val published = ws.publish(ws.review(ws.scan(project), ReleaseOptions(PackVersion("2"), rehearse = false), emptySet()))
        val directory = AuthorDirectory(published, ws)
        val imported = Files.writeString(root.resolve("demo.txt"), "draft")
        directory.apply(directory.importFiles("", listOf(imported)), setOf("demo.txt"))
        val options = ReleaseOptions(
            PackVersion("3"),
            changelog = mapOf("zh_cn" to "历史记录\n第二行 # 注释"),
            overrides = mapOf("demo.txt" to "none"),
        )
        val draft = ws.saveDraft(published, options, setOf("demo.txt"), published.releases.single().id)
        val backup = AuthorBackup(ws)
        val path = root.resolve("project.zip")
        backup.export(draft, path)
        ZipFile(path.toFile()).use { zip ->
            val entries = zip.entries().asSequence().toList()
            assertFalse(entries.any { ".git" in it.name || it.name.endsWith(".json") })
            val index = zip.getInputStream(zip.getEntry("index.dc")).bufferedReader().use { it.readText() }
            assertFalse(index.contains(source.toString()))
            val metadata = DcDocuments.readText(index).root()
            assertEquals(draft.name, metadata.getObject("project").getString("name"))
            assertEquals(1, metadata.getObject("operations").size())
            val trees = entries.filter { it.name.startsWith("trees/") }
            assertTrue(trees.isNotEmpty())
            for (entry in trees) {
                assertTrue(entry.name.endsWith(".dc"))
                val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                assertTrue(DcDocuments.readText(text).root().keySet().isNotEmpty())
            }
        }
        val newSource = Files.createDirectory(root.resolve("new"))
        val other = Files.writeString(newSource.resolve("demo.txt"), "draft")
        val restored = backup.restore(path, newSource, root.resolve("new-output"))
        val projectDir = ws.root.resolve(restored.id)
        assertEquals(restored.id, DcDocuments.read(projectDir.resolve("project.dc")).root().getString("id"))
        val operation = Files.list(projectDir.resolve("operations")).use { it.toList().single() }
        assertTrue(operation.fileName.toString().endsWith(".dc"))
        assertEquals("import", DcDocuments.read(operation).root().getString("kind"))
        assertNotEquals(draft.id, restored.id)
        assertEquals(newSource, restored.source)
        assertEquals(draft.held, restored.held)
        assertEquals(draft.draft, restored.draft)
        assertEquals(draft.draftReleaseId, restored.draftReleaseId)
        assertEquals("draft", Files.readString(other))
        assertFalse(Files.exists(restored.output))
        assertEquals(ws.baselineFiles(draft), ws.baselineFiles(restored))
        assertTrue(ws.verify(restored.releases.single()))
        assertNotEquals(draft.releases.single().archive, restored.releases.single().archive)
        val copy = AuthorDirectory(restored, ws)
        val undo = copy.undo(copy.operations().single())
        copy.apply(undo, setOf("demo.txt"))
        assertEquals("published", Files.readString(other))
        assertEquals("draft", Files.readString(file))
        assertEquals(2, ws.projects().size)
    }

    @Test
    fun rejectsUnlistedEntriesAndDamagedDataWithoutPublishingPartialProjects(@TempDir temp: Path) {
        val root = temp.toRealPath()
        val source = Files.createDirectory(root.resolve("source"))
        Files.writeString(source.resolve("demo.txt"), "content")
        val ws = AuthorWorkspace(root.resolve("projects"))
        val project = ws.create("Demo", source, root.resolve("output"))
        val backup = AuthorBackup(ws)
        val original = root.resolve("backup.zip")
        backup.export(project, original)
        assertFailsWith<IllegalArgumentException> { backup.export(project, original) }
        assertFailsWith<IllegalArgumentException> { backup.export(project, source.resolve("backup.zip")) }
        val badPaths = listOf(
            "../unsafe", "objects.git/config", "objects.git/hooks/pre-commit", "objects.git/refs/heads/main",
            "index.json",
        )
        for ((index, corruption) in (badPaths + listOf("blobs/", "trees/", "index.dc", "missing digest")).withIndex()) {
            val path = root.resolve("bad-$index.zip")
            ZipFile(original.toFile()).use { input ->
                ZipOutputStream(Files.newOutputStream(path)).use { output ->
                    for (entry in input.entries()) {
                        val bytes = input.getInputStream(entry).use { it.readBytes() }
                        if (entry.name.startsWith(corruption)) bytes[0] = 'x'.code.toByte()
                        output.putNextEntry(ZipEntry(entry.name).apply {
                            if (corruption != "missing digest") comment = entry.comment
                        })
                        output.write(bytes)
                        output.closeEntry()
                    }
                    if (corruption in badPaths) {
                        output.putNextEntry(ZipEntry(corruption))
                        output.write(1)
                        output.closeEntry()
                    }
                }
            }
            assertFailsWith<IllegalArgumentException> { backup.restore(path, source, project.output) }
            assertEquals(listOf(project), ws.projects())
            assertEquals(listOf(ws.root.resolve(project.id)), Files.list(ws.root).use { it.toList() })
        }
        assertFalse(Files.exists(root.resolve("unsafe")))
        assertEquals("content", Files.readString(source.resolve("demo.txt")))
    }
}
