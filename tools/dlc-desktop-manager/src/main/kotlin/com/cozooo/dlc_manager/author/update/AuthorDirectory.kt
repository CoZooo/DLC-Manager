package com.cozooo.dlc_manager.author.update

import com.cozooo.dlc_manager.author.AuthorDc
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant
import java.util.UUID

internal data class DirectoryItem(val path: String, val directory: Boolean, val size: Long)

internal data class FileReview(val changes: List<PackChange>, val project: String, val kind: String)

@Serializable
internal data class FileOperation(
    val id: String,
    val createdAt: String,
    val kind: String,
    @Serializable(with = IndexedEntries::class) val paths: List<String>,
    val before: String,
    val after: String,
)

internal class AuthorDirectory(
    private val project: AuthorProject,
    private val workspace: AuthorWorkspace = AuthorWorkspace(),
) {
    private val root = project.source

    private fun local(name: String): Path {
        require(root.isPlainDirectory() && root.toRealPath() == root) { "Invalid source: $root" }
        if (name.isEmpty()) return root
        checkPackPath(name)
        val path = root.resolve(name)
        require(path.futureRealPath() == path && !Files.isSymbolicLink(path)) { "Symbolic link: $name" }
        return path
    }

    private fun validate(name: String) {
        require(UpdateManifestWriter.included(name)) { "Protected or unsupported path: $name" }
        checkPackPath(name)
    }

    fun list(folder: String, release: PackRelease? = null): List<DirectoryItem> {
        val prefix = if (folder.isEmpty()) "" else "$folder/"
        val entries = if (release == null) {
            PackLinks().use { links ->
                Files.list(local(folder)).use { children ->
                    children.map { path ->
                        val name = prefix + path.fileName
                        val attrs = path.packAttributes()
                        when {
                            links.linked(path, attrs) -> null
                            attrs.isDirectory && !isExcludedDirectory(name) && isSafePackPath(name) ->
                                DirectoryItem(name, true, 0)
                            attrs.isRegularFile && UpdateManifestWriter.included(name) ->
                                DirectoryItem(name, false, attrs.size())
                            else -> null
                        }
                    }.toList().filterNotNull()
                }
            }
        } else workspace.withProject(project) { _, repo ->
            require(release in project.releases)
            repo.load(release.baseline).mapNotNull { (name, file) ->
                if (!name.startsWith(prefix)) return@mapNotNull null
                val child = name.removePrefix(prefix).substringBefore('/')
                if (prefix + child == name) DirectoryItem(name, false, file.size)
                else DirectoryItem(prefix + child, true, 0)
            }.distinctBy { it.path }
        }
        return entries.sortedWith(compareByDescending<DirectoryItem> { it.directory }.thenBy { it.path.lowercase() })
    }

    fun mkdir(folder: String, name: String) {
        require('/' !in name && name.isNotBlank())
        val path = if (folder.isEmpty()) name else "$folder/$name"
        require(UpdateManifestWriter.included("$path/file") || path in listOf("config/dlc_manager", "config/dlc_manager/desktop"))
        workspace.withProject(project) { _, _ -> Files.createDirectory(local(path)) }
    }

    private fun collect(paths: Map<String, Path>): Map<String, Path> {
        val result = sortedMapOf<String, Path>()
        PackLinks().use { links ->
            for ((name, source) in paths) {
                checkPackPath(name)
                links.walk(source) { path, suffix, attrs ->
                    val relative = if (suffix.isEmpty()) name else "$name/$suffix"
                    validate(relative)
                    require(attrs.isRegularFile) { "Unsupported file: $path" }
                    require(result.put(relative, path) == null) { "Duplicate file: $relative" }
                }
            }
        }
        return result
    }

    fun importFiles(folder: String, sources: List<Path>): FileReview = workspace.withProject(project) { _, repo ->
        val destination = local(folder)
        require(Files.isDirectory(destination, NOFOLLOW_LINKS))
        val inputs = sources.associateBy { path ->
            require(path.fileName != null && !Files.isSymbolicLink(path))
            if (folder.isEmpty()) path.fileName.toString() else "$folder/${path.fileName}"
        }
        require(inputs.size == sources.size) { "Duplicate import name" }
        review("import", repo, repo.selected(collect(inputs)))
    }

    fun archive(paths: Set<String>): FileReview = workspace.withProject(project) { _, repo ->
        val names = collect(paths.associateWith { local(it) }).keys
        review("archive", repo, names.associateWith { null })
    }

    fun restore(release: PackRelease, paths: Set<String>): FileReview = workspace.withProject(project) { _, repo ->
        require(release in project.releases)
        val selected = repo.load(release.baseline).filterKeys { name ->
            name in paths || paths.any { name.startsWith("$it/") }
        }
        review("restore", repo, selected)
    }

    private fun current(repo: PackSnapshots, paths: Set<String>): Map<String, PackFile> {
        val existing = paths.associateWith { name -> validate(name); local(name) }
            .filterValues { Files.exists(it, NOFOLLOW_LINKS) }
        return repo.selected(existing)
    }

    private fun review(kind: String, repo: PackSnapshots, target: Map<String, PackFile?>): FileReview {
        val before = current(repo, target.keys)
        val changes = target.mapNotNull { (name, next) ->
            if (before[name]?.sha256 == next?.sha256) null else PackChange(name, before[name], next)
        }
        return FileReview(changes, project.id, kind)
    }

    fun operations(): List<FileOperation> = workspace.withProject(project) { dir, _ -> readOperations(dir) }

    companion object {
        fun readOperations(dir: Path): List<FileOperation> {
            val records = dir.resolve("operations")
            if (!Files.isDirectory(records, NOFOLLOW_LINKS)) return emptyList()
            return Files.list(records).use { stream ->
                stream.filter { it.toString().endsWith(".dc") && Files.isRegularFile(it, NOFOLLOW_LINKS) }
                    .map { AuthorDc.decode<FileOperation>(Files.readString(it)) }
                    .toList().sortedByDescending { it.createdAt }
            }
        }
    }

    fun undo(operation: FileOperation): FileReview = workspace.withProject(project) { dir, repo ->
        val id = UUID.fromString(operation.id)
        val stored = AuthorDc.decode<FileOperation>(Files.readString(dir.resolve("operations/$id.dc")))
        require(stored == operation)
        val original = repo.load(operation.before)
        val expected = repo.load(operation.after)
        val result = review("undo", repo, operation.paths.associateWith { original[it] })
        for (change in result.changes) {
            check(change.before == expected[change.path]) { "Modified after operation: ${change.path}" }
        }
        result
    }

    fun apply(review: FileReview, selected: Set<String>) = workspace.withProject(project) { dir, repo ->
        require(review.project == project.id && selected.isNotEmpty())
        val changes = review.changes.filter { it.path in selected }
        require(changes.size == selected.size)
        val before = current(repo, selected)
        check(changes.all { before[it.path] == it.before }) { "Files changed since review" }
        val after = changes.mapNotNull { change -> change.after?.let { change.path to it } }.toMap()
        val operation = FileOperation(
            UUID.randomUUID().toString(), Instant.now().toString(), review.kind, selected.sorted(),
            repo.store(before, retain = true), repo.store(after, retain = true),
        )
        val records = Files.createDirectories(dir.resolve("operations"))
        records.resolve("${operation.id}.dc").writeAuthorFile(AuthorDc.encode(operation))
        PackLinks().use { links ->
            applyChanges(repo, links, changes)
        }
    }

    private fun applyChanges(repo: PackSnapshots, links: PackLinks, changes: List<PackChange>) {
        repo.git.blobs().use { objects ->
            for (change in changes) {
                checkAuthorTask()
                require(!links.linkedBelow(root, change.path)) { "Linked target: ${change.path}" }
                val target = local(change.path)
                if (change.after == null) {
                    check(target.sha256() == change.before?.sha256) { "Changed during archive: $target" }
                    Files.delete(target)
                } else {
                    Files.createDirectories(target.parent)
                    val staging = Files.createTempFile(target.parent, ".dlc-author-", ".pending")
                    try {
                        Files.newOutputStream(staging).use { objects.copy(change.after, it) }
                        if (change.after.executable) staging.toFile().setExecutable(true, true)
                        require(!links.linkedBelow(root, change.path) && local(change.path) == target)
                        if (change.before != null) {
                            check(target.sha256() == change.before.sha256) { "Changed during import: $target" }
                            Files.move(staging, target, ATOMIC_MOVE, REPLACE_EXISTING)
                        } else {
                            Files.move(staging, target)
                        }
                    } finally {
                        Files.deleteIfExists(staging)
                    }
                }
            }
        }
    }
}
