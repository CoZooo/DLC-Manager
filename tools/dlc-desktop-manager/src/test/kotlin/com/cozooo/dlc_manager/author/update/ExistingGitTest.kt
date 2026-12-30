package com.cozooo.dlc_manager.author.update

import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.*
import kotlin.test.*

class ExistingGitTest {
    @TempDir lateinit var temp: Path

    private fun git(root: Path, vararg args: String): String {
        val command = listOf(
            "git", "-C", root.toString(), "-c", "user.name=Author", "-c", "user.email=author@example.org",
            "-c", "commit.gpgsign=false", "-c", "core.autocrlf=false", "-c", "maintenance.auto=false",
        ) + args
        val child = ProcessBuilder(command).redirectErrorStream(true).apply {
            environment()["LC_ALL"] = "C"
        }.start()
        val result = child.inputStream.bufferedReader().use { it.readText().trim() }
        val exit = child.waitFor()
        if (exit != 0 && "--object-format=sha256" in args) {
            assumeFalse("unknown option" in result || "unknown hash algorithm" in result, result)
        }
        assertEquals(0, exit, result)
        return result
    }

    private fun contents(root: Path) = Files.walk(root).use { paths ->
        paths.toList().associate { path ->
            root.relativize(path) to if (path.isDirectory()) null else path.sha256() to path.getLastModifiedTime()
        }
    }

    @Test
    fun emptyRepositoryCanUseCurrentFilesWithoutCreatingACommitOrTouchingGit() {
        val source = temp.resolve("empty").createDirectories()
        git(source, "init", "-q")
        val file = source.resolve("config.txt").apply { writeText("original") }
        val history = GitBaselines.inspect(source)
        assertEquals(source.toRealPath(), history.repository?.root)
        assertTrue(history.baselines.isEmpty())
        val before = contents(source)
        val workspace = AuthorWorkspace(temp.resolve("state"))
        val project = workspace.create("Demo", source, temp.resolve("out"), useSourceGit = true)
        assertEquals(before, contents(source))
        file.writeText("next")
        assertContains(workspace.diff(workspace.scan(project), "config.txt"), "-original")
    }

    @Test
    fun nestedPackReusesObjectsAndCannotPutProjectDataOrExportsInsideTheRepository() {
        val repository = temp.resolve("repo").createDirectories()
        val source = repository.resolve("pack").createDirectories()
        val output = temp.resolve("out")
        git(repository, "init", "-q", "--object-format=sha1")
        repository.resolve("other.txt").writeText("other")
        source.resolve("config.txt").writeText("committed")
        git(repository, "add", ".")
        git(repository, "commit", "-qm", "release")
        val original = contents(repository)
        val ws = AuthorWorkspace(temp.resolve("data"))
        assertFails { ws.create("invalid", source, repository.resolve("out"), useSourceGit = true) }
        assertFails { AuthorWorkspace(repository.resolve("data")).create("invalid", source, output, useSourceGit = true) }
        assertFails { ws.create("invalid", source, output, "missing", useSourceGit = true) }
        assertFalse(ws.root.exists())
        val project = ws.create("Linked", source, output, "HEAD", useSourceGit = true)
        val managed = ws.create("Private", source, output, "HEAD")
        val blob = git(repository, "rev-parse", "HEAD:pack/config.txt")
        assertEquals(blob, ws.baselineFiles(project).values.single().blob)
        assertFalse(ws.root.resolve(project.id).resolve("objects/${blob.take(2)}/${blob.drop(2)}").exists())
        assertEquals(original, contents(repository))
        Files.move(repository.resolve(".git"), temp.resolve("git-away"))
        source.resolve("config.txt").writeText("new")
        assertEquals("git_missing", assertFailsWith<AuthorInputError> { ws.scan(project) }.key)
        assertContains(ws.diff(ws.scan(managed), "config.txt"), "+new")
        assertFalse(repository.resolve(".git").exists())
        git(repository, "init", "-q", "--object-format=sha1")
        assertEquals("git_history_missing", assertFailsWith<AuthorInputError> { ws.scan(project) }.key)
        assertFalse(output.exists())
    }

    @Test
    fun uncommittedSnapshotsSurviveReplacementOfTheStagingArea() {
        val source = temp.resolve("stage").createDirectories()
        git(source, "init", "-q")
        val text = source.resolve("example.txt").apply { writeText("first") }
        git(source, "add", ".")
        git(source, "commit", "-qm", "first")
        text.writeText("staged only")
        git(source, "add", ".")
        val ws = AuthorWorkspace(temp.resolve("data"))
        val project = ws.create("Pack", source, temp.resolve("out"), useSourceGit = true)
        text.writeText("changed")
        git(source, "add", ".")
        Files.move(source.resolve(".git"), temp.resolve("detached"))
        git(source, "init", "-q")
        val diff = ws.diff(ws.scan(project), "example.txt")
        assertContains(diff, "-staged only")
        assertContains(diff, "+changed")
    }

    @Test
    fun releasesFromLinkedWorktreeLeaveBothGitDirectoriesAndWorkingFilesUntouched() {
        val repos = temp.resolve("repositories").createDirectories()
        val main = repos.resolve("main").createDirectories()
        git(main, "init", "-q", "-b", "main")
        main.resolve("guide.txt").writeText("published")
        main.resolve("keep.txt").writeText("shared")
        git(main, "add", ".")
        git(main, "commit", "-qm", "release")
        val source = repos.resolve("work tree")
        git(main, "worktree", "add", "-q", "-b", "next", source.toString())
        val guide = source.resolve("guide.txt")
        guide.writeText("staged")
        git(source, "add", "guide.txt")
        guide.writeText("working")
        source.resolve("extra.txt").writeText("untracked")
        val before = contents(repos)
        val workspace = AuthorWorkspace(temp.resolve("projects"))
        val preview = workspace.createWithPreview(
            "Demo", source, temp.resolve("out"), gitRef = "HEAD", useSourceGit = true,
        )
        assertTrue(preview.project.useSourceGit)
        assertFalse(workspace.root.resolve(preview.project.id).resolve("objects.git").exists())
        assertEquals(listOf("extra.txt", "guide.txt"), preview.changes.map { it.path })
        assertEquals(before, contents(repos))

        val reopened = AuthorWorkspace(workspace.root)
        val first = reopened.projects().single()
        assertEquals(preview.project, first)
        val scan = reopened.scan(first)
        val diff = reopened.diff(scan, "guide.txt")
        assertContains(diff, "-published")
        assertContains(diff, "+working")
        val published = reopened.publish(reopened.review(scan, ReleaseOptions(PackVersion("2")), emptySet()))
        val release = published.releases.single()
        assertEquals("passed", release.verification)
        ZipFile(release.archive.toFile()).use { zip ->
            val paths = zip.entries().asSequence().map { it.name }.toSet()
            assertEquals(setOf("update.dc", "guide.txt", "extra.txt"), paths)
            val content = zip.getInputStream(zip.getEntry("guide.txt")).bufferedReader().use { it.readText() }
            assertEquals("working", content)
        }
        assertTrue(reopened.scan(published).changes.isEmpty())
        assertEquals(before, contents(repos))

        guide.writeText("next release")
        val afterEdit = contents(repos)
        val options = ReleaseOptions(PackVersion("3"), rehearse = false)
        val latest = reopened.publish(reopened.review(reopened.scan(published), options, emptySet()))
        val historical = workspace.historical(workspace.projects().single(), release)
        assertEquals(latest, historical.project)
        assertEquals("guide.txt", historical.changes.single().path)
        assertContains(workspace.diff(historical, "guide.txt"), "+working")
        assertEquals(afterEdit, contents(repos))
    }

    @Test
    fun backupFromSha256RepositoryRestoresAsAnIndependentManagedProject() {
        val source = temp.resolve("pack").createDirectories()
        git(source, "init", "-q", "--object-format=sha256")
        source.resolve("unchanged.txt").writeText("committed")
        val guide = source.resolve("guide.txt").apply { writeText("first") }
        git(source, "add", ".")
        git(source, "commit", "-qm", "initial")
        guide.writeText("second")
        val before = contents(source)
        val workspace = AuthorWorkspace(temp.resolve("projects"))
        val project = workspace.create("Pack", source, temp.resolve("out"), gitRef = "HEAD", useSourceGit = true)
        val baseline = workspace.baselineFiles(project)
        assertEquals(git(source, "rev-parse", "HEAD:guide.txt"), baseline.getValue("guide.txt").blob)
        val options = ReleaseOptions(PackVersion("2"), rehearse = false)
        val published = workspace.publish(workspace.review(workspace.scan(project), options, emptySet()))
        val archive = temp.resolve("backup.zip")
        AuthorBackup(workspace).export(published, archive)
        assertEquals(before, contents(source))
        Files.move(source, temp.resolve("offline"))

        val other = AuthorWorkspace(temp.resolve("another workspace"))
        val destination = temp.resolve("restored").createDirectories()
        val restored = AuthorBackup(other).restore(archive, destination, temp.resolve("other out"))
        assertFalse(restored.useSourceGit)
        assertEquals(restored, other.projects().single())
        assertTrue(other.verify(restored.releases.single()))
        assertTrue(destination.listDirectoryEntries().isEmpty())
        val directory = AuthorDirectory(restored, other)
        val paths = setOf("guide.txt", "unchanged.txt")
        directory.apply(directory.restore(restored.releases.single(), paths), paths)
        assertEquals("second", destination.resolve("guide.txt").readText())
        assertEquals("committed", destination.resolve("unchanged.txt").readText())
        assertTrue(other.scan(restored).changes.isEmpty())
    }
}
