package com.cozooo.dlc_manager.author.update

import com.cozooo.dlc_manager.client.update.DlcUpdateDcParser
import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal object AuthorArchive {
    fun write(
        archive: Path,
        git: AuthorGit,
        manifest: String,
        target: Map<String, PackFile>,
        progress: (String) -> Unit,
    ) {
        val parsed = requireNotNull(DlcUpdateManifest.fromDcObject(DlcUpdateDcParser.parse(manifest)))
        val paths = requireNotNull(parsed.fileOps).add.keys.sorted()
        ZipOutputStream(Files.newOutputStream(archive).buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("update.dc").apply { time = 0 })
            zip.write(manifest.toByteArray())
            zip.closeEntry()
            git.blobs().use { blobs ->
                for (path in paths) {
                    checkPackPath(path)
                    progress(path)
                    zip.putNextEntry(ZipEntry(path).apply { time = 0 })
                    blobs.copy(target.getValue(path), zip)
                    zip.closeEntry()
                }
            }
        }
        check(valid(archive, target)) { "Generated archive did not pass verification" }
    }

    fun valid(archive: Path, target: Map<String, PackFile>? = null): Boolean {
        val manifest = DlcUpdatePackage.fromZip(archive)?.manifest ?: return false
        val payload = manifest.fileOps?.add?.keys ?: return false
        if (manifest.version == null || manifest.unknownParameters.isNotEmpty()) return false
        val expected = payload + "update.dc"
        val seen = mutableSetOf<String>()
        return ZipFile(archive.toFile()).use { zip ->
            for (entry in zip.entries()) {
                val path = entry.name
                if (path !in expected || !seen.add(packPathKey(path)) || !isSafePackPath(path)) return false
                val hash = zip.getInputStream(entry).use { it.copyAndHash() }
                if (path != "update.dc" && target != null && hash != target[path]?.sha256) return false
            }
            seen.size == expected.size
        }
    }

    fun materialize(game: Path, git: AuthorGit, files: Map<String, PackFile>, progress: (String) -> Unit) {
        val size = files.values.sumOf { it.size }
        require(size < Files.getFileStore(game).usableSpace / 3) { "Insufficient disk space for installation rehearsal" }
        git.blobs().use { blobs ->
            for ((name, file) in files) {
                checkPackPath(name)
                progress(name)
                val path = game.resolve(name)
                Files.createDirectories(path.parent)
                Files.newOutputStream(path, StandardOpenOption.CREATE_NEW).use { blobs.copy(file, it) }
            }
        }
    }

    fun prepare(
        project: AuthorProject,
        options: ReleaseOptions,
        tree: String,
        verification: String,
        archive: Path,
    ): PackRelease {
        val id = UUID.randomUUID().toString()
        val version = options.target.version
        val name = "${options.platform}_${version.take(64)}_${id.take(8)}.zip"
        checkPackPath(name)
        return PackRelease(id, Instant.now().toString(), options.target, project.output.resolve(name),
            archive.sha256(), verification, tree, options)
    }

    fun export(archive: Path, release: PackRelease) {
        val path = release.archive
        Files.createDirectories(path.parent)
        val pending = Files.createTempFile(path.parent, ".update-", ".pending")
        try {
            Files.copy(archive, pending, StandardCopyOption.REPLACE_EXISTING)
            check(pending.sha256() == release.sha256) { "Export checksum mismatch" }
            check(!Files.exists(path)) { "Archive already exists: $path" }
            Files.move(pending, path, StandardCopyOption.ATOMIC_MOVE)
            writeChecksum(release)
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    fun writeChecksum(release: PackRelease) {
        val name = release.archive.fileName
        release.archive.resolveSibling("$name.sha256").writeAuthorFile("${release.sha256}  $name\n")
    }
}
