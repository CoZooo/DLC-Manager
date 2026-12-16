package com.cozooo.dlc_manager.client.pack

import com.cozooo.dlc_manager.client.core.DlcZipUtil
import com.cozooo.dlc_manager.client.remote.DlcRemoteLoader
import com.cozooo.dlc_manager.core.DlcType
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.name
import kotlin.io.path.outputStream
import kotlin.io.path.useDirectoryEntries

object DlcPackArchive {
    private val METADATA_PATHS = arrayOf(
        "client-overrides/metadata/pack.dc",
        "client-overrides/dlcpack_metadata/pack.dc",
        "server-overrides/metadata/pack.dc",
        "server-overrides/dlcpack_metadata/pack.dc",
        "overrides/metadata/pack.dc",
        "overrides/dlcpack_metadata/pack.dc",
        "metadata/pack.dc",
        "dlcpack_metadata/pack.dc",
    )
    private val PREVIEW_PATHS = buildSet {
        for (metadata in METADATA_PATHS) {
            add(metadata)
            val dir = metadata.substringBeforeLast('/') + "/"
            for (extension in arrayOf("png", "jpg", "jpeg", "icn", "ico", "webp")) add("${dir}icon.$extension")
        }
    }

    @JvmStatic
    fun isArchiveFileName(name: String?): Boolean {
        val normalized = name?.lowercase() ?: return false
        return normalized.endsWith(".zip") || normalized.endsWith(".mrpack")
    }

    @JvmStatic
    @Throws(IOException::class)
    fun importArchive(source: Path, directory: Path, canceled: () -> Boolean): Path? {
        if (canceled()) return null
        val name = source.fileName?.toString() ?: "pack.zip"
        val target = directory.createDirectories().resolve(if (isArchiveFileName(name)) name else "$name.zip")
        if (source.toAbsolutePath().normalize() == target.toAbsolutePath().normalize()) return target
        val staged = createTempFile(directory, ".import-", ".part")
        try {
            source.copyTo(staged, overwrite = true)
            if (canceled()) return null
            return try {
                staged.moveTo(target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                staged.moveTo(target, overwrite = true)
            }
        } finally {
            staged.deleteIfExists()
        }
    }

    @JvmStatic @Throws(IOException::class)
    fun findArchives(dlcRoot: Path): List<Path> {
        val local = dlcRoot.resolve("pack")
        val archives = mutableSetOf<Path>()
        val shadowed = mutableSetOf<Path>()
        for (entry in DlcRemoteLoader.load(dlcRoot)) {
            if (entry.type != DlcType.DLC_PACK) continue
            entry.getTargetPath()?.takeIf { it.isRegularFile() }?.let { archives.add(it.toAbsolutePath().normalize()) }
            entry.resolveTargetPath(entry.fileNameHint)?.takeIf { it.isRegularFile() }?.let {
                shadowed.add(local.resolve(it.fileName).toAbsolutePath().normalize())
            }
        }
        if (local.isDirectory()) {
            local.useDirectoryEntries { paths ->
                paths.filter { isArchiveFileName(it.name) && it.isRegularFile() }
                    .map { it.toAbsolutePath().normalize() }
                    .filterNot { it in shadowed }
                    .toCollection(archives)
            }
        }
        return archives.sorted()
    }

    @JvmStatic
    @Throws(IOException::class)
    fun extractToStaging(zipPath: Path?, dlcRoot: Path?): ExtractResult {
        if (zipPath == null || !zipPath.isRegularFile()) {
            throw IOException("DLC Pack archive is not a file")
        }
        if (dlcRoot == null) {
            throw IOException("DLC root is not available")
        }
        val normalizedZip = zipPath.toAbsolutePath().normalize()
        val identifier = readIdentifier(normalizedZip) ?: "pack"
        val stagingRoot = dlcRoot.resolve("tmp").resolve("_staging")
        val staging = DlcZipUtil.createUniqueDir(stagingRoot, identifier)
        try {
            DlcZipUtil.extractZip(normalizedZip, staging)
            return ExtractResult(staging)
        } catch (error: Throwable) {
            DlcZipUtil.deleteRecursive(staging)
            if (error is IOException) {
                throw error
            }
            throw IOException("Failed to extract DLC Pack archive: $normalizedZip", error)
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    @JvmOverloads
    fun extractPreviewToStaging(zipPath: Path?, dlcRoot: Path?, includeManifests: Boolean = false): ExtractResult {
        if (zipPath == null || !zipPath.isRegularFile() || dlcRoot == null) {
            throw IOException("DLC Pack archive or root is not available")
        }
        val staging = DlcZipUtil.createUniqueDir(dlcRoot.resolve("tmp").resolve("_staging"), "preview")
        val overrides = LinkedHashSet<String>()
        val manifests = LinkedHashSet<String>()
        try {
            DlcZipUtil.extractZip(zipPath, staging) { name ->
                val start = name.indexOf('/') + 1
                if (name.startsWith("overrides/")) overrides.add("overrides")
                if (start > 0 && name.startsWith("overrides/", start)) overrides.add(name.take(start + "overrides".length))
                when (name.substring(start)) {
                    "manifest.json", "modrinth.index.json" -> {
                        manifests.add(name)
                        includeManifests
                    }
                    in PREVIEW_PATHS -> true
                    else -> name in PREVIEW_PATHS
                }
            }
            for (dir in overrides) {
                val target = staging.resolve(dir).normalize()
                if (target.startsWith(staging)) target.createDirectories()
            }
            return ExtractResult(staging, manifests.toSet())
        } catch (error: Throwable) {
            DlcZipUtil.deleteRecursive(staging)
            if (error is IOException) throw error
            throw IOException("Failed to inspect DLC Pack archive: $zipPath", error)
        }
    }

    private fun readIdentifier(zipPath: Path): String? {
        return try {
            ZipFile(zipPath.toFile()).use { zip ->
                for (entryName in metadataEntryCandidates(zip)) {
                    val entry = zip.getEntry(entryName) ?: continue
                    if (entry.isDirectory) {
                        continue
                    }
                    val metadata = createTempFile("dlc-pack-", ".dc")
                    try {
                        zip.getInputStream(entry).use { input ->
                            metadata.outputStream().use { output -> input.copyTo(output) }
                        }
                        val parsed = DlcPackMetadata.read(metadata)
                        if (parsed.valid && parsed.metadata != null) {
                            return parsed.metadata.identifier
                        }
                    } finally {
                        try {
                            metadata.deleteIfExists()
                        } catch (_: IOException) {
                        }
                    }
                }
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun metadataEntryCandidates(zip: ZipFile): Sequence<String> = sequence {
        yieldAll(METADATA_PATHS.asList())
        val directories = zip.entries().asSequence()
            .mapNotNull { firstSegment(it.name) }
            .distinct()
            .sortedBy { it.lowercase() }
        for (dir in directories) {
            for (path in METADATA_PATHS) yield("$dir/$path")
        }
    }

    private fun firstSegment(name: String?): String? {
        if (name.isNullOrBlank()) {
            return null
        }
        val normalized = name.replace('\\', '/').trimStart('/')
        val slash = normalized.indexOf('/')
        if (slash <= 0) {
            return null
        }
        return normalized.substring(0, slash).takeIf { it.isNotBlank() && it != "." && it != ".." }
    }

    @JvmStatic
    fun deleteRecursive(path: Path?) {
        DlcZipUtil.deleteRecursive(path)
    }

    class ExtractResult @JvmOverloads constructor(
        @JvmField val stagingDir: Path,
        @JvmField val manifestPaths: Set<String> = emptySet(),
    )
}
