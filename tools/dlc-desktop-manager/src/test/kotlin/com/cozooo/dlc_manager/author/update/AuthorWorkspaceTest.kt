package com.cozooo.dlc_manager.author.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.author.AuthorDc
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.*
import kotlin.test.*

class AuthorWorkspaceTest {
    @TempDir lateinit var temp: Path
    private val workspace get() = AuthorWorkspace(temp.resolve("projects"))
    private val source get() = temp.resolve("pack").createDirectories()
    private val output get() = temp.resolve("dist")

    private fun git(vararg args: String): String {
        val child = ProcessBuilder("git", "-C", source.toString(), *args).redirectErrorStream(true).start()
        val result = child.inputStream.bufferedReader().readText()
        assertEquals(0, child.waitFor(), result)
        return result.trim()
    }

    @Test
    fun failuresDuringScanAndGitImportLeaveNoPartialProject() {
        val valid = workspace.create("Existing", source, output)
        val existing = workspace.root.resolve(valid.id)
        val untouched = workspace.root.resolve("unrelated").createDirectories()
        val keep = untouched.resolve("keep.txt").apply { writeText("keep") }
        repeat(140) { source.resolve("file-$it.txt").writeText("data $it") }
        fun checkUnchanged() {
            assertEquals(setOf(existing, untouched), workspace.root.listDirectoryEntries().toSet())
            assertEquals("keep", keep.readText())
            assertEquals(listOf(valid), workspace.projects())
            assertFalse(output.exists())
        }
        var visited = 0
        assertFailsWith<java.io.IOException> {
            workspace.create("Incomplete", source, output) {
                if (++visited == 135) {
                    assertEquals(listOf(valid), workspace.projects())
                    throw java.io.IOException("simulated failure after the first Git object batch")
                }
            }
        }
        assertEquals(135, visited)
        checkUnchanged()
        git("init", "-q")
        assertFailsWith<java.io.IOException> { workspace.create("Unknown ref", source, output, "no-such-ref") }
        checkUnchanged()
    }

    @Test
    fun invalidVersionAndCancellationLeaveNoStagingFiles() {
        val config = source.resolve("config/dlc_manager").createDirectories()
        val version = config.resolve("version.dc").apply { writeText("version = [") }
        assertFails { workspace.create("Invalid", source, output) }
        assertTrue(workspace.root.notExists())
        version.writeText("version = '2'")
        source.resolve("content.txt").writeText("unchanged")
        try {
            assertFailsWith<java.io.InterruptedIOException> {
                workspace.create("Cancelled", source, output) { Thread.currentThread().interrupt() }
            }
        } finally {
            Thread.interrupted()
        }
        assertTrue(workspace.root.notExists())
        assertEquals("unchanged", source.resolve("content.txt").readText())
        assertFalse(output.exists())
    }

    @Test
    fun initialScanAndDraftAreNativeDcAndRoundTripLiteralPaths() {
        val path = "config/汉字 [test] #3/a.b.toml"
        source.resolve(path).apply { parent.createDirectories(); writeText("data") }
        val initial = workspace.createWithPreview("演示", source, output)
        val project = initial.project
        val dir = workspace.root.resolve(project.id)
        assertTrue(initial.changes.isEmpty())
        assertEquals(project.baseline, initial.tree)
        val snapshot = DcDocuments.read(dir.resolve("${project.baseline}.dc")).root()
        assertEquals(2, dir.resolve("${project.baseline}.dc").readLines().count { it.isNotBlank() })
        val record = snapshot.getObject("files").getObject(path)
        assertEquals(source.resolve(path).sha256(), record.getString("sha256"))
        val draft = ReleaseOptions(PackVersion("2"), changelog = mapOf("zh_cn" to "第一行\n# 说明"), overrides = mapOf(path to "none"))
        val projectFile = dir.resolve("project.dc")
        projectFile.writeText("# 项目备注\n" + projectFile.readText())
        val updated = workspace.saveDraft(project, draft, setOf(path))
        val data = DcDocuments.read(dir.resolve("project.dc")).root()
        assertEquals("演示", data.getString("name"))
        assertTrue(projectFile.readText().startsWith("# 项目备注\n"))
        assertEquals(path, data.getObject("held").getString("0"))
        assertEquals("none", data.getObject("draft").getObject("overrides").getString(path))
        assertEquals(updated, workspace.projects().single())
        assertTrue(dir.listDirectoryEntries("*.json").isEmpty())
        assertEquals(listOf(dir), workspace.root.listDirectoryEntries())
    }

    @Test
    fun ignoresDlcInSavedVersionWithoutRewritingOnOpen() {
        val project = workspace.create("Pack", source, output)
        val path = workspace.root.resolve(project.id).resolve("project.dc")
        val old = path.readText().replace("[current]", "[current]\ndlc = '7'")
        assertContains(old, "dlc = '7'")
        path.writeText(old)
        assertEquals(project, workspace.projects().single())
        assertEquals(old, path.readText())
    }

    @Test
    fun choosingThePreviousReleasePinsItsCommitEvenIfTheBranchMoves() = runBlocking {
        git("init", "--quiet", "--initial-branch=published")
        val version = source.resolve("config/dlc_manager").createDirectories().resolve("version.dc")
        val page = source.resolve("guide.txt")
        fun commit(value: String) {
            version.writeText("version = '$value'\n")
            page.writeText(value)
            git("add", ".")
            git("-c", "user.name=Author", "-c", "user.email=example@localhost", "-c", "commit.gpgsign=false",
                "commit", "-qm", "Release $value")
        }
        commit("1.0")
        val initial = git("rev-parse", "HEAD")
        val controller = AuthorUpdateController(this, workspace)
        try {
            controller.start(source)
            withTimeout(10_000) {
                while (controller.busy || controller.baselineStatus == BaselineStatus.LOADING) delay(10)
            }
            assertEquals(BaselineStatus.READY, controller.baselineStatus)
            val branch = controller.baselines.single { it.kind == BaselineKind.BRANCH && it.name == "published" }
            assertFalse(controller.useSourceGit)
            controller.selectRepository(true)
            controller.selectBaseline(branch)
            controller.newName = "Pack"
            controller.newOutput = output.toString()
            assertEquals(initial, controller.selectedBaseline?.commit)
            commit("1.1")
            controller.create()
            withTimeout(15_000) { while (controller.busy) delay(10) }
            assertEquals("", controller.error)
            assertEquals(PackVersion("1.0"), controller.project?.current)
            assertEquals(PackVersion("1.1"), controller.options.target)
            assertTrue(assertNotNull(controller.project).useSourceGit)
            assertEquals(listOf("guide.txt"), controller.preview?.changes?.map { it.path })
            assertNull(controller.selectedBaseline)
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun changingTheSourceClearsGitHistoryAndAllowsASnapshotWithoutARepository() = runBlocking {
        git("init", "--quiet")
        git("-c", "user.name=Author", "-c", "user.email=example@localhost", "-c", "commit.gpgsign=false",
            "commit", "--allow-empty", "-qm", "Initial")
        val controller = AuthorUpdateController(this, workspace)
        suspend fun awaitReady() {
            withTimeout(10_000) { while (controller.busy || controller.baselineStatus == BaselineStatus.LOADING) delay(10) }
        }
        try {
            controller.start(null)
            awaitReady()
            controller.changeSource(source.toString(), debounce = false)
            awaitReady()
            val head = controller.baselines.single { it.kind == BaselineKind.HEAD }
            controller.selectRepository(true)
            controller.selectBaseline(head)
            controller.changeSource(source.toString(), debounce = false)
            awaitReady()
            assertEquals(head, controller.selectedBaseline)
            assertTrue(controller.useSourceGit)
            controller.newName = "Plain folder"
            controller.newOutput = output.toString()
            val plain = temp.resolve("plain").createDirectories()
            plain.resolve("guide.txt").writeText("Original")
            controller.changeSource(plain.toString())
            assertFalse(controller.canCreate)
            assertNull(controller.selectedBaseline)
            assertTrue(controller.baselines.isEmpty())
            awaitReady()
            assertEquals(BaselineStatus.EMPTY, controller.baselineStatus)
            assertNull(controller.gitRoot)
            controller.selectRepository(true)
            assertFalse(controller.useSourceGit)
            controller.selectBaseline(head)
            assertNull(controller.selectedBaseline)
            assertTrue(controller.canCreate)
            controller.create()
            awaitReady()
            assertEquals("", controller.error)
            assertEquals(plain.toRealPath(), controller.project?.source)
            assertTrue(assertNotNull(controller.preview).changes.isEmpty())
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun importsTheCommittedPackWithoutTouchingTheIndexAndPublishesTheReviewedBytes() {
        git("init", "--quiet")
        val config = source.resolve("config/dlc_manager").createDirectories()
        val version = config.resolve("version.dc")
        version.writeText("version = \"1.2\"\n")
        val page = config.resolve("desktop").createDirectories().resolve("说明.html")
        page.writeText("old")
        source.resolve("obsolete.txt").writeText("remove")
        git("add", ".")
        git("-c", "user.name=Author", "-c", "user.email=example@localhost", "-c", "commit.gpgsign=false",
            "commit", "-qm", "baseline")
        version.writeText("version = \"1.3\" # preserve\n")
        page.writeText("staged")
        git("add", ".")
        page.writeText("new")
        source.resolve("obsolete.txt").deleteExisting()
        config.resolve("desktop.dc").writeText("private")
        source.resolve("saves").createDirectories().resolve("level.dat").writeText("private")
        val status = git("status", "--porcelain")
        val oldIndex = git("write-tree")
        val project = workspace.create("测试", source, output, "HEAD")
        assertEquals(PackVersion("1.2"), project.current)
        assertEquals(PackVersion("1.3"), project.draft?.target)
        val preview = workspace.scan(project)
        val resource = "config/dlc_manager/desktop/说明.html"
        assertEquals(listOf(resource, "obsolete.txt"), preview.changes.map { it.path })
        assertContains(workspace.diff(preview, resource), "+new")
        val result = workspace.publish(workspace.review(preview, project.draft!!, emptySet()))
        val release = result.releases.single()
        assertEquals("passed", release.verification)
        assertTrue(workspace.verify(release))
        assertEquals(release.sha256, release.archive.resolveSibling("${release.archive.fileName}.sha256").readText().substringBefore(' '))
        ZipFile(release.archive.toFile()).use { zip ->
            assertEquals(setOf("update.dc", resource), zip.entries().asSequence().map { it.name }.toSet())
            assertEquals("new", zip.getInputStream(zip.getEntry(resource)).bufferedReader().readText())
        }
        val manifest = assertNotNull(DlcUpdatePackage.fromZip(release.archive)).manifest
        assertEquals("1.3", manifest.version?.versionNew)
        assertNull(manifest.version?.dlcOld)
        assertEquals("version = \"1.3\" # preserve\n", version.readText())
        assertEquals(status, git("status", "--porcelain"))
        assertEquals(oldIndex, git("write-tree"))
        assertEquals(result, workspace.projects().single())
        assertTrue(workspace.scan(result).changes.isEmpty())
        release.archive.appendText("tamper")
        assertFalse(workspace.verify(release))
    }

    @Test
    fun staleDraftOrChangedInputBlocksPublicationAndReceiptsRecoverAfterInterruption() {
        val project = workspace.create("A", source, output)
        val file = source.resolve("file.txt")
        file.writeText("version 2")
        val options = ReleaseOptions(PackVersion("2"), rehearse = false)
        val review = workspace.review(workspace.scan(project), options, emptySet())
        file.writeText("changed")
        assertFails { workspace.publish(review) }
        assertFalse(output.exists())
        file.writeText("version 2")
        val saved = workspace.saveDraft(project, options, emptySet())
        assertFails { workspace.publish(review) }
        assertFails { workspace.saveDraft(project, options, setOf("file.txt")) }
        val completed = workspace.publish(workspace.review(workspace.scan(saved), options, emptySet()))
        val dir = workspace.root.resolve(project.id)
        dir.resolve("pending.dc").writeText(AuthorDc.encode(completed))
        dir.resolve("project.dc").writeText(AuthorDc.encode(saved))
        assertEquals(completed, workspace.projects().single())
        assertFalse(dir.resolve("pending.dc").exists())
        assertEquals(completed, workspace.projects().single())
    }

    @Test
    fun repeatedInstallationUsesTheOriginalReleaseBaselineAndKeepsTheLatestDraft() {
        val version = source.resolve("config/dlc_manager").createDirectories().resolve("version.dc")
        version.writeText("version = \"2.1\"\n")
        val file = source.resolve("note.txt").apply { writeText("before") }
        val project = workspace.create("pack", source, output)
        file.writeText("released")
        val first = workspace.publish(workspace.review(
            workspace.scan(project), ReleaseOptions(PackVersion("2.2"), rehearse = false), emptySet(),
        ))
        file.writeText("working copy")
        val draft = ReleaseOptions(PackVersion("2.3"))
        val saved = workspace.saveDraft(first, draft, emptySet())
        val release = saved.releases.single()
        assertContains(workspace.manifest(release), "version_new")
        val checked = workspace.rehearse(saved, release)
        assertEquals("passed", checked.releases.single().verification)
        assertEquals(draft, checked.draft)
        assertEquals("working copy", file.readText())
        assertEquals(checked, workspace.projects().single())
    }

    @Test
    fun excludingThenIncludingAFileDoesNotForgetItsPublishedContents() {
        val cached = source.resolve("cache").createDirectories().resolve("entry.txt").apply { writeText("old") }
        val original = workspace.create("pack", source, output)
        cached.writeText("new")
        source.resolve("changed.txt").writeText("changed")
        val filtered = workspace.configure(original, "pack", output, listOf("cache/**"), false)
        val preview = workspace.scan(filtered)
        assertEquals(listOf("changed.txt"), preview.changes.map { it.path })
        val review = workspace.review(preview, ReleaseOptions(PackVersion("2"), rehearse = false), emptySet())
        cached.writeText("changed after review")
        val published = workspace.publish(review)
        val unfiltered = workspace.configure(published, "pack", output, emptyList(), false)
        val change = workspace.scan(unfiltered).changes.single()
        assertEquals("cache/entry.txt", change.path)
        assertNotNull(change.before)
        assertNotNull(change.after)
    }

    @Test
    fun manualMovesAndSkippedOverwritesKeepASeparateInstallerSnapshot() {
        val config = source.resolve("config").createDirectories()
        config.resolve("a.txt").writeText("original")
        val userFile = config.resolve("preferences.txt").apply { writeText("user") }
        val initial = workspace.create("pack", source, output)
        userFile.writeText("incoming")
        val options = ReleaseOptions(
            PackVersion("2"),
            advancedDc = "[file.move]\n'config/a.txt' = 'config/b.txt'",
            overrides = mapOf("config/preferences.txt" to "false"),
        )
        val project = workspace.publish(workspace.review(workspace.scan(initial), options, emptySet()))
        assertTrue(workspace.scan(project).changes.isEmpty())
        val release = project.releases.single()
        assertNotEquals(release.baseline, release.installed)
        val repo = PackSnapshots(workspace.root.resolve(project.id))
        val installed = repo.load(release.installed)
        assertTrue("config/a.txt" !in installed)
        assertEquals(setOf("config/b.txt", "config/preferences.txt"), installed.keys)
        assertEquals(repo.load(initial.baseline)["config/preferences.txt"]?.sha256, installed["config/preferences.txt"]?.sha256)
        assertEquals("incoming", userFile.readText())
    }

    @Test
    fun preservesLeadingSpacesInNestedFileNamesThroughInstallAndRollback() {
        val folder = source.resolve("config/slashblade").createDirectories()
        val name = "sjap_adder-ModuleSwitch.toml"
        val spaced = folder.resolve(" $name").apply { writeText("enabled = false") }
        val other = folder.resolve(name).apply { writeText("keep = true") }
        val path = "config/slashblade/ $name"
        val otherPath = "config/slashblade/$name"
        git("init", "-q")
        git("add", ".")
        git("-c", "user.name=Author", "-c", "user.email=example@localhost", "-c", "commit.gpgsign=false",
            "commit", "-qm", "SlashBlade baseline")
        val project = workspace.create("SlashBlade", source, output, "HEAD")
        val snapshots = PackSnapshots(workspace.root.resolve(project.id))
        fun publish(previous: AuthorProject, version: String): AuthorProject {
            val preview = workspace.scan(previous)
            assertEquals(listOf(path), preview.changes.map { it.path })
            val updated = workspace.publish(workspace.review(preview, ReleaseOptions(PackVersion(version)), emptySet()))
            val release = updated.releases.first()
            assertEquals("passed", release.verification)
            val installed = snapshots.load(release.installed)
            assertEquals(other.sha256(), installed.getValue(otherPath).sha256)
            assertEquals(if (spaced.exists()) spaced.sha256() else null, installed[path]?.sha256)
            return updated
        }

        spaced.writeText("enabled = true")
        val modified = publish(project, "2")
        ZipFile(modified.releases.first().archive.toFile()).use { zip ->
            assertEquals(setOf("update.dc", path), zip.entries().asSequence().map { it.name }.toSet())
        }
        spaced.deleteExisting()
        val removed = publish(modified, "3")
        val manifest = assertNotNull(DlcUpdatePackage.fromZip(removed.releases.first().archive)).manifest
        assertEquals(listOf(path), assertNotNull(manifest.fileOps).del)
    }

    @Test
    fun unsafeRenameCannotSilentlyBecomeADeletion() {
        if (java.io.File.separatorChar == '\\') return
        val original = source.resolve("mods").createDirectories().resolve("mod.jar").apply { writeText("payload") }
        val project = workspace.create("pack", source, output)
        Files.move(original, original.resolveSibling("aux.jar"))
        assertFailsWith<IllegalArgumentException> { workspace.scan(project) }
    }

    @Test
    fun arbitraryLinkedFilesAndFoldersAreNotPackagedFromDiskOrGit() {
        val shared = temp.resolve("shared").createDirectories()
        val external = shared.resolve("outside.jar").apply { writeText("external") }
        val config = source.resolve("config").createDirectories()
        val settings = config.resolve("pack.toml").apply { writeText("original") }
        val resources = source.resolve("arbitrary/custom").createDirectories()
        createDirectoryLink(source.resolve("launcher cache"), shared)
        createDirectoryLink(resources.resolve("共用目录"), Path.of("../../config"))
        createDirectoryLink(resources.resolve("cycle"), Path.of(".."))
        createDirectoryLink(resources.resolve("file.jar"), external)
        createDirectoryLink(resources.resolve("dangling"), temp.resolve("missing"))
        val links = setOf("launcher cache", "arbitrary/custom/共用目录", "arbitrary/custom/cycle",
            "arbitrary/custom/file.jar", "arbitrary/custom/dangling")
        val project = workspace.create("shared", source, output)
        assertEquals(setOf("config/pack.toml"), workspace.baselineFiles(project).keys)
        git("init", "-q")
        git("add", ".")
        git("-c", "user.name=Author", "-c", "user.email=example@localhost", "-c", "commit.gpgsign=false",
            "commit", "-qm", "Shared launcher directories")
        val fromGit = workspace.create("Git", source, output, "HEAD")
        assertEquals(project.baseline, fromGit.baseline)
        settings.writeText("updated")
        val preview = workspace.scan(fromGit)
        assertEquals(links, preview.skippedLinks)
        assertTrue(AuthorAudit.inspect(fromGit.source, workspace.baselineFiles(fromGit)).entries.isEmpty())
        assertEquals(listOf("config/pack.toml"), preview.changes.map { it.path })
        val result = workspace.publish(workspace.review(preview, ReleaseOptions(PackVersion("2")), emptySet()))
        ZipFile(result.releases.first().archive.toFile()).use { zip ->
            assertEquals(setOf("update.dc", "config/pack.toml"), zip.entries().asSequence().map { it.name }.toSet())
        }
        assertEquals("external", external.readText())
        assertTrue(links.all { Files.isSymbolicLink(source.resolve(it)) })
    }

    @Test
    fun replacingAPublishedFolderWithALinkDoesNotDeleteItsContents() {
        val versions = source.resolve("versions").createDirectories()
        versions.resolve("v1.json").writeText("original")
        source.resolve("keep.txt").writeText("keep")
        val project = workspace.create("pack", source, output)
        val baseline = workspace.baselineFiles(project)
        assertEquals(setOf("versions/v1.json", "keep.txt"), baseline.keys)
        val shared = Files.move(versions, temp.resolve("shared"))
        createDirectoryLink(versions, shared)
        source.resolve("note.txt").writeText("new")
        val preview = workspace.scan(project)
        assertEquals(listOf("note.txt"), preview.changes.map { it.path })
        val options = ReleaseOptions(PackVersion("2"), rehearse = false)
        assertFailsWith<IllegalArgumentException> {
            workspace.review(preview, options.copy(advancedDc = "[file.move]\n'keep.txt' = 'versions/other.txt'"), emptySet())
        }
        val review = workspace.review(preview, options, emptySet())
        assertFalse(review.manifest.contains("versions/"))
        val published = workspace.publish(review)
        assertEquals(baseline["versions/v1.json"], workspace.baselineFiles(published)["versions/v1.json"])
        assertEquals("original", shared.resolve("v1.json").readText())
        Files.move(versions, temp.resolve("old-link"))
        val deletion = workspace.scan(published)
        assertEquals("versions/v1.json", deletion.changes.single().path)
        val pending = workspace.review(deletion, ReleaseOptions(PackVersion("3"), rehearse = false), emptySet())
        createDirectoryLink(versions, shared)
        assertFailsWith<IllegalStateException> { workspace.publish(pending) }
    }

    private fun createDirectoryLink(link: Path, target: Path) {
        try {
            Files.createSymbolicLink(link, target)
        } catch (e: java.nio.file.FileSystemException) {
            assumeTrue(java.io.File.separatorChar != '\\', "Symbolic link creation unavailable: ${e.reason}")
            throw e
        }
    }

    @Test
    fun hardLinksAreNotPackagedButSameContentCopiesAreIndependent() {
        val external = temp.resolve("cache.jar").apply { writeText("cached") }
        val folder = source.resolve("mods/custom").createDirectories()
        val linked = Files.createLink(folder.resolve("asset.jar"), external)
        Files.createLink(folder.resolve("alias.jar"), external)
        val copy = Files.copy(external, folder.resolve("copy.jar"))
        val project = workspace.create("pack", source, output)
        assertEquals(setOf("mods/custom/copy.jar"), workspace.baselineFiles(project).keys)
        git("init", "-q")
        git("add", ".")
        git("-c", "user.name=Author", "-c", "user.email=example@localhost", "-c", "commit.gpgsign=false",
            "commit", "-qm", "Launcher assets")
        assertEquals(project.baseline, workspace.create("Git", source, output, "HEAD").baseline)
        external.writeText("launcher updated")
        copy.writeText("author updated")
        val preview = workspace.scan(project)
        assertEquals(setOf("mods/custom/asset.jar", "mods/custom/alias.jar"), preview.skippedLinks)
        assertEquals(listOf("mods/custom/copy.jar"), preview.changes.map { it.path })
        val result = workspace.publish(workspace.review(preview, ReleaseOptions(PackVersion("2")), emptySet()))
        assertTrue(Files.isSameFile(linked, external))
        assertEquals("launcher updated", linked.readText())
        ZipFile(result.releases.first().archive.toFile()).use { zip ->
            assertEquals(setOf("update.dc", "mods/custom/copy.jar"), zip.entries().asSequence().map { it.name }.toSet())
        }
    }

    @Test
    fun historicalExportRechecksLinksAndDoesNotDeleteParentsOfSharedFiles() {
        val first = workspace.create("pack", source, output)
        val path = source.resolve("entry")
        val file = source.resolve("launcher.dat")
        fun publish(previous: AuthorProject, version: String): AuthorProject {
            val options = ReleaseOptions(PackVersion(version), rehearse = false)
            return workspace.publish(workspace.review(workspace.scan(previous), options, emptySet()))
        }
        path.writeText("v1")
        file.writeText("v1")
        val second = publish(first, "2")
        val older = second.releases.single()
        file.writeText("v2")
        val latest = publish(second, "3")
        val preview = workspace.historical(latest, older)
        assertEquals("launcher.dat", preview.changes.single().path)
        val pending = workspace.review(preview, ReleaseOptions(PackVersion("4"), rehearse = false), emptySet())
        Files.createLink(temp.resolve("shared.dat"), file)
        assertFailsWith<IllegalStateException> { workspace.publish(pending) }
        assertTrue(workspace.historical(latest, older).changes.isEmpty())

        Files.move(path, temp.resolve("old"))
        path.createDirectories()
        Files.createLink(path.resolve("shared.dat"), file)
        source.resolve("sibling.dat").writeText("independent")
        val changes = workspace.scan(latest).changes.map { it.path }
        assertEquals(listOf("sibling.dat"), changes)
    }

    @Test
    fun linkedVersionMetadataIsNotReadOrTreatedAsADeletion() {
        val config = source.resolve("config/dlc_manager").createDirectories()
        config.resolve("config.dc").writeText("a = 1")
        val shared = temp.resolve("shared").createDirectories()
        shared.resolve("version.dc").writeText("version = '99'")
        val initial = workspace.create("before", source, output)
        Files.move(config, temp.resolve("previous"))
        createDirectoryLink(config, shared)
        val preview = workspace.scan(initial)
        assertTrue(preview.changes.isEmpty())
        assertTrue("config/dlc_manager" in preview.skippedLinks)
        assertEquals(PackVersion("1.0.0"), workspace.create("after", source, output).current)
    }

    @Test
    fun rejectsOverlappingDirectoriesAndLinkedSourceRoots() {
        assertFails { workspace.create("inside", source, source.resolve("output")) }
        assertFails { AuthorWorkspace(source.resolve("state")).create("recursive", source, output) }
        val link = temp.resolve("linked-root")
        createDirectoryLink(link, source)
        assertFails { workspace.create("link", link, output) }
        assertTrue(workspace.projects().isEmpty())
    }
}
