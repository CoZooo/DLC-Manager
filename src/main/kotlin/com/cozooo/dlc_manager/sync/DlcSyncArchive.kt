package com.cozooo.dlc_manager.sync

import com.cozooo.dlc_manager.core.DlcFileMatch
import com.cozooo.dlc_manager.core.DlcResourceHistory
import java.io.IOException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlin.io.path.*
import java.util.function.BooleanSupplier
import java.util.zip.*

object DlcSyncArchive {
    @OptIn(ExperimentalPathApi::class)
    private inline fun Path.visitResources(canceled: BooleanSupplier, sorted: Boolean, visit: (Path) -> Unit) {
        check(canceled)
        val checked = walk(PathWalkOption.INCLUDE_DIRECTORIES).onEach {
            check(canceled)
        }
        for (entry in if (sorted) checked.sorted() else checked) {
            if (sorted) check(canceled)
            if (entry.isSymbolicLink()) throw DlcSyncFailure("symbolic_resource")
            visit(entry)
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun size(path: Path): Long {
        if (!path.isDirectory()) return path.fileSize()
        var size = 0L
        path.visitResources({ false }, sorted = false) { child ->
            if (child.isRegularFile()) size = Math.addExact(size, child.fileSize())
        }
        return size
    }

    @JvmStatic
    @Throws(IOException::class)
    fun inventory(root: Path, canceled: BooleanSupplier): List<DlcSyncModel.File> = buildList {
        if (!root.isDirectory()) return@buildList
        root.visitResources(canceled, sorted = true) { path ->
            if (path.isRegularFile()) add(DlcSyncModel.File(path.relativeTo(root).invariantSeparatorsPathString, path.fileSize(), DlcFileMatch.hash(path)))
        }
    }

    @JvmStatic @Throws(IOException::class) fun reusable(root: Path, existing: List<DlcSyncModel.File>, canceled: BooleanSupplier): List<DlcSyncModel.File> {
        val files = existing.associateBy { it.id }
        return inventory(root, canceled).filter { DlcSyncModel.same(it, files[it.id]) }
    }
    private fun child(root: Path, name: String): Path {
        if (name.isBlank() || name.contains('\\') || name.contains(':') || name.startsWith('/') || name.split('/').any { it.isEmpty() || it == "." || it == ".." }) throw DlcSyncFailure("invalid_reuse_path")
        val path = root.resolve(name).normalize()
        if (!path.startsWith(root) || path == root) throw DlcSyncFailure("resource_escape")
        var part: Path? = path
        while (part != null && part.startsWith(root)) {
            if (part.isSymbolicLink()) throw DlcSyncFailure("symbolic_resource")
            part = part.parent
        }
        return path
    }
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun pack(source: Path, archive: Path, canceled: BooleanSupplier, reused: List<DlcSyncModel.File> = emptyList()) {
        val omitted = reused.mapTo(hashSetOf()) { it.id }
        archive.toAbsolutePath().normalize().parent?.createDirectories()
        ZipOutputStream(archive.outputStream()).use { output ->
            output.setLevel(0)
            val buffer = ByteArray(65536)
            source.visitResources(canceled, sorted = true) { child ->
                if (child == source) return@visitResources
                val relative = child.relativeTo(source).invariantSeparatorsPathString
                val file = child.isRegularFile()
                if (file && relative in omitted) return@visitResources
                output.putNextEntry(ZipEntry(if (child.isDirectory()) "$relative/" else relative))
                if (file) child.inputStream().use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        check(canceled)
                        output.write(buffer, 0, count)
                    }
                }
                output.closeEntry()
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun install(
        archive: Path, target: Path, size: Long, hash: String, journal: DlcSyncModel.Journal,
        canceled: BooleanSupplier, reused: List<DlcSyncModel.File> = emptyList(),
    ) {
        if (!target.parent.exists()) journal.capture(target)
        target.parent.createDirectories()
        val staging = createTempDirectory(target.parent, ".dlc-sync-")
        try {
            var received = 0L
            for (file in reused) {
                check(canceled)
                val source = child(target, file.id)
                val destination = child(staging, file.id)
                if (!source.isRegularFile() || source.fileSize() != file.size || DlcFileMatch.fullHash(source) != file.hash) throw DlcSyncFailure("reused_changed", "${file.id}")
                destination.parent.createDirectories()
                source.copyTo(destination)
                received = Math.addExact(received, file.size)
                if (received > size) throw DlcSyncFailure("archive_size")
            }
            ZipInputStream(archive.inputStream()).use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val entry = input.nextEntry ?: break
                    check(canceled)
                    val name = entry.name
                    if (name.contains('\\') || name.contains(':') || name.startsWith('/')) throw DlcSyncFailure("invalid_archive_path")
                    val path = staging.resolve(name).normalize()
                    if (!path.startsWith(staging) || path == staging) throw DlcSyncFailure("archive_escape")
                    if (entry.isDirectory) path.createDirectories()
                    else {
                        path.parent.createDirectories()
                        path.outputStream(StandardOpenOption.CREATE_NEW).use { output ->
                            while (true) {
                                val count = input.read(buffer); if (count == -1) break
                                check(canceled); received = Math.addExact(received, count.toLong())
                                if (received > size) throw DlcSyncFailure("archive_size")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                }
            }
            if (received != size || DlcFileMatch.fullHash(staging) != hash) throw DlcSyncFailure("directory_integrity")
            check(canceled); journal.capture(target); DlcResourceHistory.delete(target)
            try { staging.moveTo(target, StandardCopyOption.ATOMIC_MOVE) }
            catch (_: IOException) { staging.moveTo(target) }
        } finally { DlcResourceHistory.delete(staging) }
    }
    private fun check(canceled: BooleanSupplier) {
        if (canceled.asBoolean || Thread.currentThread().isInterrupted) throw DlcSyncFailure("canceled")
    }
}
