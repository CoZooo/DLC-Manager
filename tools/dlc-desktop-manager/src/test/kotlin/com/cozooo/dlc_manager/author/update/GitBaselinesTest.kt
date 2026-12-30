package com.cozooo.dlc_manager.author.update

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GitBaselinesTest {
    @TempDir
    lateinit var root: Path

    private fun git(vararg args: String): String {
        val command = listOf(
            "git", "-C", root.toString(), "-c", "user.name=Author", "-c", "user.email=author@example.org",
            "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false",
        ) + args
        val child = ProcessBuilder(command).redirectErrorStream(true).start()
        val result = child.inputStream.bufferedReader().use { it.readText().trim() }
        assertEquals(0, child.waitFor(), result)
        return result
    }

    private fun commit(message: String): String {
        git("add", ".")
        git("commit", "-qm", message)
        return git("rev-parse", "HEAD")
    }

    @Test
    fun emptyFoldersAndUnbornBranchesHaveNoHistory() {
        assertTrue(GitBaselines.discover(root.resolve("missing")).isEmpty())
        assertTrue(GitBaselines.discover(root).isEmpty())
        git("init", "-q")
        assertTrue(GitBaselines.discover(root).isEmpty())
    }

    @Test
    fun capturesCommitIdsWithoutCheckingOutOrTouchingIndexAndIgnoresNonCommits() {
        git("init", "-q", "-b", "main")
        val file = root.resolve("notes.txt")
        file.writeText("1")
        val first = commit("版本 一")
        git("tag", "v1")
        git("tag", "-a", "发布", "-m", "tag description")
        git("tag", "not-a-commit", "HEAD:notes.txt")
        git("branch", "release/one")
        git("update-ref", "refs/remotes/origin/release", first)
        git("symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/release")
        file.writeText("2")
        val second = commit("version two")
        file.writeText("staged")
        git("add", "notes.txt")
        file.writeText("working")
        val choices = GitBaselines.discover(root)
        assertEquals(GitBaseline(BaselineKind.HEAD, "HEAD", second, "version two"), choices.first())
        val tags = choices.filter { it.kind == BaselineKind.TAG }
        assertEquals(setOf("v1", "发布"), tags.map { it.name }.toSet())
        assertTrue(tags.all { it.commit == first && it.subject == "版本 一" })
        val branch = choices.single { it.kind == BaselineKind.BRANCH && it.name == "release/one" }
        assertEquals(first, branch.commit)
        assertEquals("origin/release", choices.single { it.kind == BaselineKind.REMOTE }.name)
        assertEquals(first, choices.single { it.kind == BaselineKind.COMMIT }.commit)
        assertEquals(second, git("rev-parse", "HEAD"))
        assertEquals("staged", git("show", ":notes.txt"))
        assertEquals("working", file.readText())
        git("branch", "-f", "release/one", second)
        assertEquals(first, git("rev-parse", branch.commit))
    }

    @Test
    fun subdirectoryOffersOnlyRevisionsWithTheModpackAndImportUsesRelativePaths() {
        val repo = root.resolve("repo").createDirectories()
        val workspace = AuthorWorkspace(root.resolve("state"))
        root = repo
        git("init", "-q", "-b", "main")
        root.resolve("unrelated").writeText("skip")
        commit("before pack")
        git("tag", "unrelated")
        val source = root.resolve("pack 子目录").createDirectories()
        assertTrue(GitBaselines.discover(source).isEmpty())
        source.resolve("example.txt").writeText("old")
        val baseline = commit("add pack")
        git("tag", "with-pack")
        source.resolve("example.txt").writeText("current")
        val choices = GitBaselines.discover(source)
        assertTrue(choices.all { it.commit == baseline })
        val tag = choices.single { it.kind == BaselineKind.TAG }
        assertEquals("with-pack", tag.name)
        val project = workspace.create("pack", source, root.resolveSibling("dist"), tag.commit)
        assertEquals(setOf("example.txt"), workspace.baselineFiles(project).keys)
        assertEquals("example.txt", workspace.scan(project).changes.single().path)
    }
}
