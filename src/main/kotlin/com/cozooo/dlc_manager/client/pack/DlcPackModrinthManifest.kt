package com.cozooo.dlc_manager.client.pack

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.core.DlcPathUtil
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createDirectories
import kotlin.io.path.fileSize
import kotlin.io.path.inputStream
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.name

object DlcPackModrinthManifest {
    fun interface Downloader {
        @Throws(IOException::class)
        fun download(url: String, directory: Path, name: String, size: Long, progress: DlcDownloadService.ProgressListener?, cancel: DlcDownloadService.CancelChecker?): Path
    }

    private val sha1Pattern = Regex("(?i)[0-9a-f]{40}")
    private val sha512Pattern = Regex("(?i)[0-9a-f]{128}")

    @OptIn(ExperimentalSerializationApi::class)
    @JvmStatic
    @Throws(IOException::class)
    fun read(path: Path): List<FileRef> {
        try {
            val index = path.inputStream().use { Json.decodeFromStream(JsonObject.serializer(), it) }
            if (index.text("formatVersion") != "1" || index.text("game") != "minecraft") {
                throw IOException("Unsupported Modrinth pack format or game")
            }
            val paths = HashSet<String>()
            return java.util.List.copyOf(index.getValue("files").jsonArray.map { it.jsonObject.readFile(paths) })
        } catch (error: RuntimeException) {
            throw IOException("Invalid modrinth.index.json", error)
        }
    }

    private fun JsonObject.text(key: String) = requireNotNull(getValue(key).jsonPrimitive.contentOrNull)

    private fun JsonObject.readFile(paths: MutableSet<String>): FileRef {
        val relative = text("path").replace('\\', '/')
        if (':' in relative || '\u0000' in relative || relative.split('/').any { it.isEmpty() || it == "." || it == ".." } ||
            !paths.add(relative.lowercase())
        ) {
            throw IOException("Invalid or duplicate Modrinth file path: $relative")
        }
        val hashes = getValue("hashes").jsonObject
        val sha1 = hashes.text("sha1")
        val sha512 = hashes.text("sha512")
        if (!sha1Pattern.matches(sha1) || !sha512Pattern.matches(sha512)) {
            throw IOException("Invalid Modrinth file hashes: $relative")
        }
        val size = text("fileSize").toBigDecimal().longValueExact()
        if (size < 0) throw IOException("Invalid Modrinth file size: $relative")
        val downloads = getValue("downloads").jsonArray.map {
            val uri = URI.create(it.jsonPrimitive.content)
            if (!uri.scheme.equals("https", true) || uri.host == null || uri.userInfo != null || uri.fragment != null) {
                throw IOException("Invalid Modrinth download URL: $relative")
            }
            uri.toASCIIString()
        }
        if (downloads.isEmpty()) throw IOException("Missing Modrinth download URLs: $relative")
        val env = get("env")?.jsonObject
        return FileRef(relative, sha1, sha512, size, downloads, env.environment("client"), env.environment("server"))
    }

    private fun JsonObject?.environment(side: String): String = when (val value = this?.text(side) ?: "required") {
        "required", "optional", "unsupported" -> value
        else -> throw IOException("Invalid Modrinth environment: $side")
    }

    @JvmStatic
    fun filesForEnvironment(pack: DlcPackPackage): List<FileRef> {
        val server = DlcPlatformServices.isDedicatedServer()
        return pack.modrinthFiles.filter {
            (if (server) it.server else it.client) != "unsupported" &&
                !DlcPackInstallPlan.isMetadataFile(it.path) && !DlcPackInstallPlan.isIgnoredModpackJarPath(it.path)
        }
    }

    @JvmStatic
    fun resolveManifestRequirements(pack: DlcPackPackage?): List<FileRef> {
        if (pack == null || pack.format != DlcPackPackage.Format.MODRINTH) return emptyList()
        return filesForEnvironment(pack).filter { !hasOverride(pack, it.path) }
    }

    @JvmStatic
    fun resolveManifestTargets(pack: DlcPackPackage): List<DlcPackInstallPlan.FileEntry> = filesForEnvironment(pack).filter { !hasOverride(pack, it.path) }
        .map { DlcPackInstallPlan.FileEntry(pack.manifestFile ?: pack.root, it.path) }

    @JvmStatic @Throws(IOException::class, InterruptedException::class)
    fun downloadManifestFiles(pack: DlcPackPackage, staging: Path, packDir: Path, cancel: DlcDownloadService.CancelChecker?, progress: DlcPackInstaller.ProgressListener?): List<DlcPackInstallPlan.FileEntry> {
        return downloadManifestFiles(pack, staging, packDir, cancel, progress, DlcDownloadService::downloadKnown)
    }

    @JvmStatic @Throws(IOException::class, InterruptedException::class)
    fun downloadManifestFiles(pack: DlcPackPackage, staging: Path, packDir: Path, cancel: DlcDownloadService.CancelChecker?, progress: DlcPackInstaller.ProgressListener?, downloader: Downloader): List<DlcPackInstallPlan.FileEntry> {
        val files = filesForEnvironment(pack).filterNot { hasOverride(pack, it.path) }
        val completed = AtomicInteger()
        val cache = packDir.resolve("mr_cache")
        val workDir = staging.resolve("mr_manifest")
        return files.downloadInOrder(finishAll = true) { index, file ->
            try {
                checkCanceled(cancel)
                val cached = DlcPathUtil.resolveInside(cache, file.path)
                if (!verifyFile(cached, file)) {
                    file.downloadTo(cached, workDir.resolve(index.toString()), downloader, cancel) { done, total ->
                        val fraction = if (total > 0) (done.toFloat() / total).coerceAtMost(1f) else 0f
                        progress?.onProgress("Downloading ${file.path}", (completed.get() + fraction) / files.size)
                    }
                }
                checkCanceled(cancel)
                val done = completed.incrementAndGet()
                progress?.onProgress("Resolved ${file.path}", done.toFloat() / files.size)
                DlcPackInstallPlan.FileEntry(cached, file.path)
            } catch (error: IOException) {
                throw error
            } catch (error: Exception) {
                throw IOException("Failed to download Modrinth pack files", error)
            }
        }
    }

    private fun FileRef.downloadTo(
        cached: Path,
        directory: Path,
        downloader: Downloader,
        cancel: DlcDownloadService.CancelChecker?,
        progress: DlcDownloadService.ProgressListener,
    ) {
        var failure: IOException? = null
        for (url in downloads) {
            checkCanceled(cancel)
            try {
                val output = downloader.download(url, directory, cached.name, fileSize, progress, cancel)
                if (!verifyFile(output, this)) throw IOException("Modrinth file integrity check failed: $path")
                cached.parent.createDirectories()
                output.moveTo(cached, overwrite = true)
                return
            } catch (error: DlcDownloadService.DownloadCanceledException) {
                throw error
            } catch (error: IOException) {
                failure = error
            }
        }
        throw failure ?: IOException("Failed to download $path")
    }

    private fun hasOverride(pack: DlcPackPackage, relative: String) = pack.installRoots().any { it.resolve(relative).isRegularFile() }

    private fun checkCanceled(cancel: DlcDownloadService.CancelChecker?) {
        if (Thread.currentThread().isInterrupted || cancel?.isCanceled() == true) throw DlcDownloadService.DownloadCanceledException("canceled")
    }

    @JvmStatic @Throws(IOException::class)
    fun verifyFile(path: Path, file: FileRef): Boolean =
        path.isRegularFile() && path.fileSize() == file.fileSize && DlcDownloadUtil.matchesHashes(path, file.sha512, file.sha1)

    class FileRef(@JvmField val path: String, @JvmField val sha1: String, @JvmField val sha512: String, @JvmField val fileSize: Long,
        downloads: List<String>, @JvmField val client: String, @JvmField val server: String) {
        @JvmField val downloads: List<String> = java.util.List.copyOf(downloads)
    }
}
