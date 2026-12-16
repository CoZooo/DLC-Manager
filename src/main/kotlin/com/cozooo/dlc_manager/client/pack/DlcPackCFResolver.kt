package com.cozooo.dlc_manager.client.pack

import com.cozooo.dlc_manager.client.download.DlcCurseForgeClient
import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate
import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.client.download.DlcSharedService
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo

object DlcPackCFResolver {
    private const val SELECTING_SOURCE_STATUS = "dlc_manager.pack.selecting_source"

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun resolveManifestTargets(pack: DlcPackPackage?): List<DlcPackInstallPlan.FileEntry> {
        if (pack == null || pack.format != DlcPackPackage.Format.CURSEFORGE || pack.manifestFiles.isEmpty()) {
            return emptyList()
        }
        return pack.manifestFiles.asSequence()
            .mapNotNull { resolveManifestTarget(pack, it) }
            .distinctBy { it.relativePath }
            .map { DlcPackInstallPlan.FileEntry(pack.manifestFile ?: pack.root, it.relativePath) }
            .toList()
    }

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun resolveManifestRequirements(pack: DlcPackPackage?): List<ManifestRequirement> {
        if (pack == null || pack.format != DlcPackPackage.Format.CURSEFORGE || pack.manifestFiles.isEmpty()) {
            return emptyList()
        }
        return pack.manifestFiles.mapNotNull { ref ->
            val target = resolveManifestTarget(pack, ref) ?: return@mapNotNull null
            ManifestRequirement(ref.projectId, ref.fileId, target.fileName, target.relativePath)
        }
    }

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun downloadManifestFiles(
        pack: DlcPackPackage?,
        staging: Path,
        packDir: Path,
        cancelChecker: DlcDownloadService.CancelChecker?,
    ): List<DlcPackInstallPlan.FileEntry> {
        return downloadManifestFiles(pack, staging, packDir, cancelChecker, null)
    }

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun downloadManifestFiles(
        pack: DlcPackPackage?,
        staging: Path,
        packDir: Path,
        cancelChecker: DlcDownloadService.CancelChecker?,
        progressListener: DlcPackInstaller.ProgressListener?,
    ): List<DlcPackInstallPlan.FileEntry> {
        if (pack == null || pack.format != DlcPackPackage.Format.CURSEFORGE || pack.manifestFiles.isEmpty()) {
            return emptyList()
        }
        val downloadRoot = staging.resolve("manifest")
        val cacheRoot = packDir.resolve("cf_cache")
        val entries = ArrayList<DlcPackInstallPlan.FileEntry>()
        val downloads = ArrayList<ManifestDownload>()
        val seenRelative = LinkedHashSet<String>()
        progressListener?.onProgress(SELECTING_SOURCE_STATUS, -1f)
        for (ref in pack.manifestFiles) {
            if (cancelChecker?.isCanceled() == true) {
                throw DlcDownloadService.DownloadCanceledException("canceled")
            }
            val target = resolveManifestTarget(pack, ref) ?: continue
            if (!seenRelative.add(target.relativePath)) {
                continue
            }
            val candidates = DlcDownloadCandidate.curseForgeCandidates(target.file)
            val candidate = candidates.firstOrNull() ?: continue
            val cached = cacheRoot.resolve(target.targetDirectory).resolve(target.fileName)
            if (!isUsableCachedFile(cached, candidate)) {
                cached.deleteIfExists()
                val outputDir = downloadRoot.resolve(target.targetDirectory).resolve(safeSegment(ref.projectId)).resolve(safeSegment(ref.fileId))
                downloads.add(ManifestDownload(target, candidates, cached, outputDir))
            } else {
                entries.add(DlcPackInstallPlan.FileEntry(cached, target.relativePath))
            }
        }
        if (downloads.isNotEmpty()) {
            entries.addAll(downloadManifestFilesConcurrent(downloads, cancelChecker, progressListener))
        }
        progressListener?.onProgress("Resolved CurseForge manifest files", 1f)
        return entries
    }

    private fun downloadManifestFilesConcurrent(
        downloads: List<ManifestDownload>,
        cancelChecker: DlcDownloadService.CancelChecker?,
        progressListener: DlcPackInstaller.ProgressListener?,
    ): List<DlcPackInstallPlan.FileEntry> {
        val progress = ManifestProgress(downloads.size)
        return downloads.downloadInOrder(finishAll = false) { index, download ->
            try {
                val downloaded = downloadManifestFile(download, index, progress, cancelChecker, progressListener)
                download.cached.parent.createDirectories()
                downloaded.moveTo(download.cached, overwrite = true)
                val fraction = progress.update(index, 1f)
                progressListener?.onProgress("Resolved ${download.target.fileName}", fraction)
                DlcPackInstallPlan.FileEntry(download.cached, download.target.relativePath)
            } catch (error: IOException) {
                throw error
            } catch (error: InterruptedException) {
                throw error
            } catch (error: Exception) {
                throw IOException(error)
            }
        }
    }

    private class ManifestProgress(size: Int) {
        private val fractions = FloatArray(size)
        private var sum = 0.0

        @Synchronized
        fun update(index: Int, fraction: Float): Float {
            val next = fraction.coerceIn(0f, 1f)
            sum += next.toDouble() - fractions[index]
            fractions[index] = next
            return (sum / fractions.size).toFloat().coerceIn(0f, 1f)
        }

        @Synchronized
        fun hasProgress() = sum > 0.0
    }

    private fun downloadManifestFile(
        download: ManifestDownload,
        index: Int,
        progress: ManifestProgress,
        cancelChecker: DlcDownloadService.CancelChecker?,
        progressListener: DlcPackInstaller.ProgressListener?,
    ): Path {
        var lastError: IOException? = null
        for (candidate in download.candidates) {
            if (cancelChecker?.isCanceled() == true) {
                throw DlcDownloadService.DownloadCanceledException("canceled")
            }
            progress.update(index, 0f)
            try {
                val downloaded = DlcDownloadService.downloadKnown(
                    candidate.url,
                    download.outputDir,
                    download.target.fileName,
                    candidate.expectedSize,
                    manifestProgressListener(download.target.fileName, index, progress, progressListener),
                    cancelChecker,
                )
                verifyDownloaded(downloaded, candidate)
                return downloaded
            } catch (ex: DlcDownloadService.DownloadCanceledException) {
                throw ex
            } catch (ex: IOException) {
                lastError = ex
            }
        }
        throw lastError ?: IOException("download failed")
    }

    private fun manifestProgressListener(
        fileName: String,
        index: Int,
        progress: ManifestProgress,
        progressListener: DlcPackInstaller.ProgressListener?,
    ): DlcDownloadService.ProgressListener {
        return object : DlcDownloadService.StatusProgressListener {
            override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
                val fileProgress = if (totalBytes > 0) downloadedBytes / totalBytes.toFloat() else 0f
                val fraction = progress.update(index, fileProgress)
                progressListener?.onProgress("Downloading $fileName", fraction)
            }

            override fun onStatusKey(statusKey: String) {
                if (statusKey == "selecting_source" && !progress.hasProgress()) {
                    progressListener?.onProgress(SELECTING_SOURCE_STATUS, -1f)
                } else if (statusKey == "downloading" && !progress.hasProgress()) {
                    progressListener?.onProgress("Downloading $fileName", 0f)
                }
            }
        }
    }

    private fun resolveManifestTarget(pack: DlcPackPackage, ref: DlcPackManifest.FileRef): ManifestTarget? {
        val file = DlcCurseForgeClient.fetchFile(ref.projectId, ref.fileId)
            ?: throw IOException("Failed to resolve CurseForge file: ${ref.projectId}/${ref.fileId}")
        val mod = DlcCurseForgeClient.fetchMod(ref.projectId)
        if (file.url.isNullOrBlank()) {
            throw IOException("Failed to resolve CurseForge file: ${ref.projectId}/${ref.fileId}")
        }
        var fileName = DlcDownloadUtil.sanitizeFileName(file.fileName)
        if (fileName.isNullOrBlank()) {
            fileName = DlcDownloadUtil.sanitizeFileName(DlcDownloadUtil.extractFileNameFromUrl(file.url))
        }
        if (fileName.isNullOrBlank()) {
            throw IOException("CurseForge file name is not available: ${ref.projectId}/${ref.fileId}")
        }
        if (DlcPackInstallPlan.isIgnoredModpackJarFileName(fileName)) {
            return null
        }
        val targetDirectory = targetDirectory(file, mod, fileName)
        val relative = targetDirectory.resolve(fileName).toString().replace('\\', '/')
        if (hasBundledOverride(pack, relative)) {
            return null
        }
        return ManifestTarget(file, targetDirectory, fileName, relative)
    }

    private fun targetDirectory(file: DlcCurseForgeClient.CurseForgeFile?, mod: DlcCurseForgeClient.CurseForgeMod?, fileName: String?): Path {
        return Path.of(resolveTargetDirectoryName(file, mod, fileName))
    }

    @JvmStatic
    fun resolveTargetDirectoryName(file: DlcCurseForgeClient.CurseForgeFile?, mod: DlcCurseForgeClient.CurseForgeMod?): String {
        return resolveTargetDirectoryName(file, mod, null)
    }

    @JvmStatic
    fun resolveTargetDirectoryName(file: DlcCurseForgeClient.CurseForgeFile?, mod: DlcCurseForgeClient.CurseForgeMod?, fileName: String?): String {
        if (isJarFileName(fileName)) {
            return "mods"
        }
        var type = normalize(file?.classSlug)
        if (type == null) {
            type = normalize(mod?.classSlug)
        }
        if (type != null) {
            if (type.contains("resource") || type.contains("texture")) {
                return "resourcepacks"
            }
            if (isDataPackSlug(type)) {
                return "datapacks"
            }
        }
        if (mod != null) {
            for (slug in mod.categorySlugs) {
                val normalized = normalize(slug) ?: continue
                if (normalized.contains("resource") || normalized.contains("texture")) {
                    return "resourcepacks"
                }
                if (isDataPackSlug(normalized)) {
                    return "datapacks"
                }
            }
        }
        return "resourcepacks"
    }

    private fun isJarFileName(fileName: String?): Boolean {
        return fileName?.trim()?.lowercase()?.endsWith(".jar") == true
    }

    private fun isDataPackSlug(value: String?): Boolean {
        val normalized = value?.trim()?.lowercase() ?: return false
        return when (normalized) {
            "datapack",
            "data-pack",
            "data packs",
            "data-packs",
            "datapacks" -> true
            else -> normalized.contains("data pack")
                || normalized.contains("data-pack")
                || normalized.contains("datapack")
        }
    }

    private fun hasBundledOverride(pack: DlcPackPackage?, relative: String?): Boolean {
        val normalized = DlcPackMeta.normalizeRelativePath(relative) ?: return false
        return pack != null && pack.installRoot.resolve(normalized).exists()
    }

    private fun safeSegment(value: String?): String {
        val sanitized = DlcDownloadUtil.sanitizeFileName(value)
        return if (sanitized.isNullOrBlank()) "_" else sanitized
    }

    private fun isUsableCachedFile(path: Path, candidate: DlcDownloadCandidate): Boolean {
        if (!path.isRegularFile()) {
            return false
        }
        return try {
            verifyDownloaded(path, candidate)
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun verifyDownloaded(path: Path, candidate: DlcDownloadCandidate) =
        DlcSharedService.verifyDownloadedFile(path, candidate, null, null)

    private fun normalize(value: String?): String? {
        return value?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
    }

    private class ManifestTarget(
        val file: DlcCurseForgeClient.CurseForgeFile,
        val targetDirectory: Path,
        val fileName: String,
        val relativePath: String,
    )

    class ManifestRequirement(
        @JvmField val projectId: String,
        @JvmField val fileId: String,
        @JvmField val fileName: String,
        @JvmField val relativePath: String,
    )

    private class ManifestDownload(
        val target: ManifestTarget,
        val candidates: List<DlcDownloadCandidate>,
        val cached: Path,
        val outputDir: Path,
    )
}
