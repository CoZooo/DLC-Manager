package com.cozooo.dlc_manager.author.update

import com.cozooo.dlc_manager.author.AuthorDc
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal class AuthorBackup(private val workspace: AuthorWorkspace = AuthorWorkspace()) {
    @Serializable
    private data class Index(
        val format: String,
        val project: AuthorProject,
        @Serializable(with = IndexedEntries::class) val operations: List<FileOperation>,
        val trees: Map<String, String>,
        @Serializable(with = StringEntries::class) val archives: Set<String>,
    )

    fun export(project: AuthorProject, file: Path) = workspace.withProject(project) { dir, repository ->
        val target = file.futureRealPath()
        require(!Files.exists(file, NOFOLLOW_LINKS) && target.parent != null && !target.startsWith(project.repositoryRoot) &&
            !target.startsWith(workspace.root.toRealPath())) { "Choose a new backup outside the modpack and author data" }
        val operations = AuthorDirectory.readOperations(dir)
        val portable = project.copy(
            source = Path.of("source"), output = Path.of("output"), gitRoot = null,
            releases = project.releases.map { it.copy(archive = Path.of("${it.id}.zip")) },
        )
        val trees = validate(portable, operations)
        val temp = Files.createTempFile(target.parent, ".author-backup-", ".pending")
        try {
            ZipOutputStream(Files.newOutputStream(temp).buffered()).use { zip ->
                val blobs = linkedMapOf<String, PackFile>()
                val indexes = trees.associateWith { tree ->
                    val files = repository.load(tree)
                    register(files, blobs)
                    zip.metadata("trees/$tree.dc", PackSnapshots.encodeIndex(files))
                }
                repository.git.blobs().use { reader ->
                    for ((id, blob) in blobs) {
                        zip.putNextEntry(ZipEntry("blobs/$id"))
                        reader.copy(blob, zip)
                        zip.closeEntry()
                    }
                }
                val archives = mutableSetOf<String>()
                for (release in project.releases) {
                    if (!Files.exists(release.archive, NOFOLLOW_LINKS)) continue
                    require(Files.isRegularFile(release.archive, NOFOLLOW_LINKS) &&
                        release.archive.toRealPath() == release.archive) { "Invalid release path" }
                    zip.putNextEntry(ZipEntry("releases/${release.id}.zip"))
                    val hash = Files.newInputStream(release.archive, NOFOLLOW_LINKS).use { it.copyAndHash(zip) }
                    require(hash == release.sha256) { "Modified release: ${release.id}" }
                    zip.closeEntry()
                    archives.add(release.id)
                }
                val index = Index(FORMAT, portable, operations, indexes, archives)
                zip.metadata(INDEX, AuthorDc.encode(index))
            }
            checkAuthorTask()
            Files.move(temp, target, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
        Unit
    }

    fun restore(file: Path, source: Path, output: Path): AuthorProject {
        require(source.isAbsolute && output.isAbsolute && source.isPlainDirectory())
        val pack = source.toRealPath()
        val destination = output.futureRealPath()
        workspace.validateDirectories(pack, destination)
        return ZipFile(file.toFile()).use { zip ->
            val index = AuthorDc.decode<Index>(zip.metadata(INDEX))
            require(index.format == FORMAT) { "Unsupported backup format" }
            val trees = validate(index.project, index.operations)
            require(trees == index.trees.keys && index.archives.all { id -> index.project.releases.any { it.id == id } })
            val blobs = linkedMapOf<String, PackFile>()
            for ((tree, hash) in index.trees) {
                val files = PackSnapshots.decodeIndex(zip.metadata("trees/$tree.dc", hash))
                register(files, blobs)
            }
            val expected = mutableSetOf(INDEX)
            trees.mapTo(expected) { "trees/$it.dc" }
            blobs.keys.mapTo(expected) { "blobs/$it" }
            index.archives.mapTo(expected) { "releases/$it.zip" }
            var bytes = 0L
            for (entry in zip.entries()) {
                require(expected.remove(entry.name) && entry.size >= 0) { "Unexpected backup entry: ${entry.name}" }
                bytes = Math.addExact(bytes, entry.size)
            }
            require(expected.isEmpty()) { "Incomplete backup" }
            val id = UUID.randomUUID().toString()
            val result = workspace.root.resolve(id)
            val restored = index.project.copy(
                id = id, source = pack, output = destination, revision = 0,
                releases = index.project.releases.map { it.copy(archive = result.resolve("releases/${it.id}.zip")) },
            )
            workspace.createProjectDirectory(id) { dir ->
                require(bytes < Files.getFileStore(dir).usableSpace / 2) { "Insufficient space to restore project" }
                val repo = PackSnapshots(dir)
                repo.git.init(gitObjectFormat(restored.original))
                for (batch in blobs.values.chunked(64)) {
                    withAuthorTemp(dir) { temp ->
                        val files = batch.map { blob ->
                            temp.resolve(blob.blob).also { path ->
                                zip.extract("blobs/${blob.blob}", path, blob.sha256, blob.size)
                            }
                        }
                        require(repo.git.store(files) == batch.map { it.blob }) { "Unexpected Git object ID" }
                    }
                }
                for ((tree, hash) in index.trees) {
                    val files = PackSnapshots.decodeIndex(zip.metadata("trees/$tree.dc", hash))
                    require(repo.store(files, retain = true) == tree) { "Git tree does not match snapshot" }
                }
                val releases = dir.resolve("releases")
                if (index.archives.isNotEmpty()) Files.createDirectory(releases)
                for (release in restored.releases) {
                    if (release.id !in index.archives) continue
                    val path = releases.resolve("${release.id}.zip")
                    zip.extract("releases/${release.id}.zip", path, release.sha256)
                    AuthorArchive.writeChecksum(release.copy(archive = path))
                }
                val records = dir.resolve("operations")
                if (index.operations.isNotEmpty()) Files.createDirectory(records)
                for (operation in index.operations) {
                    records.resolve("${operation.id}.dc").writeAuthorFile(AuthorDc.encode(operation))
                }
                restored
            }
        }
    }

    private fun validate(project: AuthorProject, operations: List<FileOperation>): Set<String> {
        require(project.name.isNotBlank() && project.source == Path.of("source") && project.output == Path.of("output"))
        require(!project.useSourceGit)
        AuthorExclusions(project.excludes)
        val ids = mutableSetOf<String>()
        val trees = linkedSetOf(gitId(project.original), gitId(project.baseline))
        require(project.held.all(UpdateManifestWriter::included))
        for (release in project.releases) {
            val id = UUID.fromString(release.id).toString()
            require(id == release.id && ids.add(id) && release.archive == Path.of("$id.zip") && HASH.matches(release.sha256))
            Instant.parse(release.createdAt)
            trees.add(gitId(release.baseline))
            trees.add(gitId(release.installed))
        }
        require(project.draftReleaseId == null || project.draftReleaseId in ids)
        for (operation in operations) {
            require(UUID.fromString(operation.id).toString() == operation.id && ids.add(operation.id))
            Instant.parse(operation.createdAt)
            require(operation.kind in setOf("import", "archive", "restore", "undo"))
            require(operation.paths.all(UpdateManifestWriter::included))
            trees.add(gitId(operation.before))
            trees.add(gitId(operation.after))
        }
        return trees
    }

    private fun register(files: Map<String, PackFile>, blobs: MutableMap<String, PackFile>) {
        val seen = mutableSetOf<String>()
        for ((path, blob) in files) {
            require(UpdateManifestWriter.included(path) && seen.add(packPathKey(path))) { "Invalid snapshot path: $path" }
            require(HASH.matches(blob.sha256) && blob.size >= 0)
            val existing = blobs.putIfAbsent(gitId(blob.blob), blob)
            require(existing == null || (existing.size == blob.size && existing.sha256 == blob.sha256))
        }
    }

    private fun ZipOutputStream.metadata(name: String, text: String): String {
        val bytes = text.toByteArray()
        require(bytes.size in 1..LIMIT) { "Invalid backup metadata size" }
        val hash = bytes.inputStream().copyAndHash()
        putNextEntry(ZipEntry(name).apply { if (name == INDEX) comment = hash })
        write(bytes)
        closeEntry()
        return hash
    }

    private fun ZipFile.metadata(name: String, digest: String? = null): String {
        val entry = requireNotNull(getEntry(name)) { "Missing $name" }
        require(entry.size in 1..LIMIT.toLong()) { "Invalid metadata size" }
        val bytes = getInputStream(entry).use { it.readNBytes(LIMIT + 1) }
        require(bytes.size.toLong() == entry.size)
        require(bytes.inputStream().copyAndHash() == (digest ?: entry.comment)) { "Backup checksum mismatch: $name" }
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    private fun ZipFile.extract(name: String, path: Path, hash: String, size: Long? = null) {
        val entry = requireNotNull(getEntry(name))
        require(size == null || size == entry.size) { "Invalid length for $name" }
        getInputStream(entry).use { input ->
            val actual = Files.newOutputStream(path, CREATE_NEW).use { input.copyAndHash(it, entry.size) }
            require(actual == hash && input.read() == -1) { "Backup checksum mismatch: $name" }
        }
    }

    private companion object {
        const val INDEX = "index.dc"
        const val FORMAT = "dlc-desktop-author/2"
        const val LIMIT = 32 * 1024 * 1024
        val HASH = Regex("[0-9a-f]{64}")
    }
}
