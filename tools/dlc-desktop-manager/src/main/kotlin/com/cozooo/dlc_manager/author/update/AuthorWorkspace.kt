package com.cozooo.dlc_manager.author.update

import com.cozooo.dlc_manager.author.AuthorDc
import com.cozooo.dlc_manager.client.update.DlcUpdateDcParser
import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import com.cozooo.dlc_manager.core.DlcUserPaths
import java.nio.channels.FileChannel
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption
import java.util.UUID
import java.util.zip.ZipFile

internal class AuthorWorkspace(internal val root: Path = DlcUserPaths.stateDir().resolve("author/projects")) {
    fun projects(): List<AuthorProject> {
        if (!Files.isDirectory(root)) return emptyList()
        return Files.list(root).use { paths ->
            paths.filter { Files.isDirectory(it, NOFOLLOW_LINKS) && Files.isRegularFile(it.resolve(PROJECT), NOFOLLOW_LINKS) }
                .map { dir -> locked(dir.fileName.toString()) { read(it) } }
                .toList().sortedBy { it.name.lowercase() }
        }
    }

    fun create(
        name: String,
        source: Path,
        output: Path,
        gitRef: String = "",
        useSourceGit: Boolean = false,
        progress: (String) -> Unit = {},
    ): AuthorProject = createWithPreview(name, source, output, gitRef, useSourceGit, progress).project

    fun createWithPreview(
        name: String,
        source: Path,
        output: Path,
        gitRef: String = "",
        useSourceGit: Boolean = false,
        progress: (String) -> Unit = {},
    ): PackPreview {
        require(name.isNotBlank()) { "Project name required" }
        require(source.isPlainDirectory()) { "Invalid source: $source" }
        val pack = source.toRealPath()
        require(pack.parent != null) { "Invalid source: $pack" }
        val destination = output.futureRealPath()
        val linked = if (useSourceGit) {
            GitBaselines.repository(pack) ?: throw AuthorInputError("git_missing")
        } else null
        validateDirectories(linked?.root ?: pack, destination)
        val id = UUID.randomUUID().toString()
        return stageProject(id, PackPreview::project) { dir ->
            val repo = PackSnapshots(dir, linked)
            val local = repo.version(pack)
            repo.git.init()
            val scan = repo.scan(pack, progress)
            val (files, version) = if (gitRef.isBlank()) {
                scan.files to local
            } else repo.import(pack, gitRef.trim(), progress, scan.skippedLinks)
            val current = version ?: local ?: PackVersion("1.0.0")
            val project = AuthorProject(
                id, name.trim(), pack, destination, current, repo.store(files, retain = true),
                draft = local?.takeIf { it != current }?.let { ReleaseOptions(it) },
                gitRoot = linked?.root?.toString(),
            )
            if (gitRef.isBlank()) {
                PackPreview(project, emptyList(), project.baseline, false, scan.skippedLinks)
            } else compare(repo, project, repo.store(scan.files), false, scan.skippedLinks)
        }
    }

    internal fun createProjectDirectory(id: String, build: (Path) -> AuthorProject): AuthorProject =
        stageProject(id, { it }, build)

    private fun <T> stageProject(id: String, projectOf: (T) -> AuthorProject, build: (Path) -> T): T {
        require(UUID.fromString(id).toString() == id)
        val destination = root.resolve(id)
        checkAuthorTask()
        val created = ArrayDeque<Path>()
        try {
            val missing = generateSequence(root.toAbsolutePath()) { it.parent }
                .takeWhile { Files.notExists(it, NOFOLLOW_LINKS) }.toList()
            for (path in missing.asReversed()) {
                try {
                    Files.createDirectory(path)
                    created.addFirst(path)
                } catch (e: FileAlreadyExistsException) {
                    if (!path.isPlainDirectory()) throw e
                }
            }
            require(root.isPlainDirectory() && Files.notExists(destination, NOFOLLOW_LINKS))
            return withAuthorTemp(root) { staging ->
                val dir = Files.createDirectory(staging.resolve("project"))
                val result = build(dir)
                val project = projectOf(result)
                require(project.id == id)
                write(dir, project)
                checkAuthorTask()
                Files.move(dir, destination, ATOMIC_MOVE)
                result
            }
        } catch (failure: Throwable) {
            for (path in created) {
                try {
                    Files.deleteIfExists(path)
                } catch (_: DirectoryNotEmptyException) {
                    break
                } catch (cleanup: Exception) {
                    failure.addSuppressed(cleanup)
                    break
                }
            }
            throw failure
        }
    }

    fun saveDraft(
        project: AuthorProject,
        options: ReleaseOptions,
        held: Set<String>,
        draftReleaseId: String? = null,
    ): AuthorProject = withProject(project) { directory, _ ->
        require(draftReleaseId == null || project.releases.any { it.id == draftReleaseId })
        val next = project.copy(
            draft = options, held = held.toSet(), revision = project.revision + 1, draftReleaseId = draftReleaseId,
        )
        write(directory, next)
        next
    }

    fun configure(
        project: AuthorProject,
        name: String,
        output: Path,
        excludes: List<String>,
        watch: Boolean,
    ): AuthorProject = withProject(project) { dir, _ ->
        require(name.isNotBlank() && output.isAbsolute)
        val destination = output.futureRealPath()
        validateDirectories(project.repositoryRoot, destination)
        val patterns = excludes.map(String::trim).filter(String::isNotEmpty).distinct()
        AuthorExclusions(patterns)
        val updated = project.copy(
            name = name.trim(), output = destination, excludes = patterns, watch = watch, revision = project.revision + 1,
        )
        write(dir, updated)
        updated
    }

    fun baselineFiles(project: AuthorProject): Map<String, PackFile> =
        withProject(project) { _, repo -> repo.load(project.baseline) }

    fun scan(project: AuthorProject, progress: (String) -> Unit = {}): PackPreview =
        withProject(project) { _, repo ->
            validateDirectories(project.repositoryRoot, project.output)
            val scan = repo.scan(project.source, progress, project.excludes)
            compare(repo, project, repo.store(scan.files), false, scan.skippedLinks)
        }

    fun historical(project: AuthorProject, release: PackRelease): PackPreview =
        withProject(project) { _, repo ->
            require(release in project.releases) { "Unknown release" }
            compare(repo, project, release.baseline, true, PackLinks.skippedIn(project.source, project.excludes))
        }

    private fun compare(
        repo: PackSnapshots,
        project: AuthorProject,
        tree: String,
        history: Boolean,
        skippedLinks: Set<String>,
    ): PackPreview {
        val from = repo.load(project.baseline)
        val to = repo.load(tree)
        val rules = AuthorExclusions(project.excludes, skippedLinks)
        val changes = (from.keys + to.keys).sorted().mapNotNull { path ->
            if (rules.excludes(path)) return@mapNotNull null
            val before = from[path]
            val after = to[path]
            if (before?.sha256 == after?.sha256) null else PackChange(path, before, after)
        }
        return PackPreview(project, changes, tree, history, skippedLinks)
    }

    fun diff(preview: PackPreview, path: String): String =
        withProject(preview.project) { _, repo ->
            val change = preview.changes.first { it.path == path }
            val small = maxOf(change.before?.size ?: 0, change.after?.size ?: 0) <= 1024 * 1024
            repo.git.diff(preview.project.baseline, preview.tree, path, small)
        }

    fun review(preview: PackPreview, options: ReleaseOptions, held: Set<String>): PackReview =
        withProject(preview.project) { _, repo ->
            PackReview(preview, options, held.toSet(), render(repo, preview, options, held))
        }

    private fun render(repo: PackSnapshots, preview: PackPreview, options: ReleaseOptions, held: Set<String>): String {
        val selected = preview.changes.filterNot { it.path in held }
        val before = repo.load(preview.project.baseline)
        val target = repo.load(preview.tree)
        val manifest = repo.git.blobs().use { blobs ->
            UpdateManifestWriter.render(
                preview.project.current, options, selected, before = before, target = target, read = blobs::read,
            )
        }
        if (options.advancedDc.isNotBlank()) {
            UpdateManifestWriter.validateAdvanced(
                manifest, before, target, preview.project.excludes, preview.skippedLinks,
            )
        }
        return manifest
    }

    fun verify(release: PackRelease): Boolean = Files.isRegularFile(release.archive, NOFOLLOW_LINKS) &&
        release.archive.sha256() == release.sha256 && AuthorArchive.valid(release.archive)

    fun manifest(release: PackRelease): String {
        check(verify(release)) { "Missing or modified package: ${release.archive}" }
        return ZipFile(release.archive.toFile()).use { zip ->
            zip.getInputStream(zip.getEntry("update.dc")).bufferedReader().use { it.readText() }
        }
    }

    fun rehearse(
        project: AuthorProject,
        release: PackRelease,
        progress: (String) -> Unit = {},
    ): AuthorProject = withProject(project) { dir, repo ->
        val index = project.releases.indexOf(release)
        require(index >= 0) { "Unknown release" }
        val baseline = project.releases.getOrNull(index + 1)?.installed ?: project.original
        var installed = release.installed
        val status = withAuthorTemp(dir) { work ->
            val archive = Files.copy(release.archive, work.resolve("update.zip"))
            check(verify(release.copy(archive = archive))) { "Modified package: ${release.archive}" }
            val game = Files.createDirectory(work.resolve("game"))
            AuthorArchive.materialize(game, repo.git, repo.load(baseline), progress)
            InstallRehearsal.run(game, archive, { result ->
                installed = repo.store(repo.scan(result, progress).files, retain = true)
            }, progress)
        }
        val releases = project.releases.toMutableList()
        releases[index] = release.copy(verification = status, installed = installed)
        val updated = project.copy(releases = releases, revision = project.revision + 1)
        write(dir, updated)
        updated
    }

    fun publish(review: PackReview, progress: (String) -> Unit = {}): AuthorProject {
        val (preview, options, held, manifest) = review
        val project = preview.project
        return withProject(project) { dir, repo ->
            validateDirectories(project.repositoryRoot, project.output)
            val target = repo.load(preview.tree)
            val before = repo.load(project.baseline)
            fun recheck() {
                if (preview.historical) {
                    if (PackLinks.skippedIn(project.source, project.excludes) != preview.skippedLinks) {
                        throw AuthorSourceChanged()
                    }
                } else {
                    val current = repo.scan(project.source, progress, project.excludes)
                    if (current.files != target || current.skippedLinks != preview.skippedLinks) {
                        throw AuthorSourceChanged()
                    }
                }
            }
            require(compare(repo, project, preview.tree, preview.historical, preview.skippedLinks) == preview) { "Invalid preview" }
            require(render(repo, preview, options, held) == manifest) { "Release changed since review" }
            recheck()
            withAuthorTemp(dir) { work ->
                val archive = work.resolve("update.zip")
                AuthorArchive.write(archive, repo.git, manifest, target, progress)
                val deployed = project.releases.firstOrNull()?.installed?.let(repo::load) ?: before
                var installed: String? = null
                val verification = if (options.rehearse) {
                    val game = Files.createDirectory(work.resolve("game"))
                    AuthorArchive.materialize(game, repo.git, deployed, progress)
                    InstallRehearsal.run(game, archive, { result ->
                        installed = repo.store(repo.scan(result, progress).files, retain = true)
                    }, progress)
                } else "disabled"
                recheck()
                val applied = before.toSortedMap()
                for (change in preview.changes) {
                    if (change.path in held) continue
                    if (change.after == null) applied.remove(change.path) else applied[change.path] = change.after
                }
                val tree = repo.store(applied, retain = true)
                val release = AuthorArchive.prepare(project, options, tree, verification, archive).copy(
                    installed = installed ?: projectedInstall(repo, deployed, applied, manifest, preview, held),
                )
                val next = project.copy(
                    current = options.target, baseline = tree, releases = listOf(release) + project.releases,
                    draft = null, held = emptySet(), revision = project.revision + 1, draftReleaseId = null,
                )
                checkAuthorTask()
                validateDirectories(project.repositoryRoot, project.output)
                dir.resolve(PENDING).writeAuthorFile(AuthorDc.encode(next))
                AuthorArchive.export(archive, release)
                write(dir, next)
                Files.deleteIfExists(dir.resolve(PENDING))
                next
            }
        }
    }

    private fun projectedInstall(
        repo: PackSnapshots,
        deployed: Map<String, PackFile>,
        applied: Map<String, PackFile>,
        manifest: String,
        preview: PackPreview,
        held: Set<String>,
    ): String {
        val ops = requireNotNull(DlcUpdateManifest.fromDcObject(DlcUpdateDcParser.parse(manifest))?.fileOps)
        require(ops.modify.isEmpty()) { "Manual text replacements require a local installation rehearsal" }
        val files = deployed.toSortedMap()
        for ((from, to) in ops.move) {
            require(to !in files) { "Occupied destination: $to" }
            files[to] = requireNotNull(files.remove(from)) { "Missing move source: $from" }
        }
        for (change in preview.changes) {
            val name = change.path
            if (name in held) continue
            val mode = ops.add[name]?.overrideMode
            if (name in files && (mode == DlcUpdateManifest.OverrideMode.FALSE || mode == DlcUpdateManifest.OverrideMode.NONE)) continue
            if (name in applied) files[name] = applied.getValue(name) else files.remove(name)
        }
        return repo.store(files, retain = true)
    }

    internal fun validateDirectories(source: Path, output: Path) {
        val data = root.futureRealPath()
        require(!data.startsWith(source) && !source.startsWith(data)) { "Author data and source must be separate" }
        if (output.futureRealPath() != output || output.startsWith(source) || output.startsWith(data)) {
            throw AuthorInputError("output_invalid")
        }
        require(!Files.exists(output) || Files.isDirectory(output)) { "Not a directory: $output" }
    }

    internal fun <T> withProject(project: AuthorProject, action: (Path, PackSnapshots) -> T): T =
        locked(project.id) { dir ->
            check(read(dir) == project) { "Project changed in another session; reopen before continuing" }
            val linked = project.gitRoot?.let { root ->
                GitBaselines.repository(project.source)?.takeIf {
                    it.root == Path.of(root) && it.format == gitObjectFormat(project.original)
                } ?: throw AuthorInputError("git_missing")
            }
            action(dir, PackSnapshots(dir, linked))
        }

    private fun <T> locked(id: String, block: (Path) -> T): T {
        require(UUID.fromString(id).toString() == id)
        val dir = root.resolve(id)
        require(Files.isDirectory(dir, NOFOLLOW_LINKS))
        return FileChannel.open(dir.resolve("project.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE, NOFOLLOW_LINKS)
            .use { channel -> channel.lock().use { block(dir) } }
    }

    private fun write(dir: Path, project: AuthorProject) {
        val file = dir.resolve(PROJECT)
        file.writeAuthorFile(AuthorDc.update(file, project))
    }

    private fun read(dir: Path): AuthorProject {
        val project = AuthorDc.decode<AuthorProject>(Files.readString(dir.resolve(PROJECT)))
        require(project.id == dir.fileName.toString())
        val pending = dir.resolve(PENDING)
        if (!Files.isRegularFile(pending, NOFOLLOW_LINKS)) return project
        val next = AuthorDc.decode<AuthorProject>(Files.readString(pending))
        if (project != next) {
            val release = next.releases.first()
            require(next.id == project.id && next.revision == project.revision + 1 &&
                next.releases.drop(1) == project.releases && release.archive.parent == project.output)
            if (Files.exists(release.archive, NOFOLLOW_LINKS)) {
                check(verify(release)) { "Interrupted export checksum mismatch: ${release.archive}" }
                AuthorArchive.writeChecksum(release)
                write(dir, next)
                Files.delete(pending)
                return next
            }
        }
        Files.delete(pending)
        return project
    }

    private companion object {
        const val PROJECT = "project.dc"
        const val PENDING = "pending.dc"
    }
}
