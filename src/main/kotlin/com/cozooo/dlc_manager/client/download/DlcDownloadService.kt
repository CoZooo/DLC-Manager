package com.cozooo.dlc_manager.client.download

import com.cozooo.dlc_manager.client.update.DlcUpdateJournal
import com.cozooo.dlc_manager.core.DlcConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.SocketTimeoutException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.moveTo
import kotlin.io.path.outputStream

object DlcDownloadService {
    private const val MEDIAFILEZ_HOST = "mediafilez.forgecdn.net"
    private const val EDGE_FORGECDN_HOST = "edge.forgecdn.net"
    private const val MODRINTH_CDN_HOST = "cdn.modrinth.com"
    private const val MIRROR_HOST = "mod.mcimirror.top"
    private const val MIRROR_COMPARE_WINDOW_MS = 3000L
    private const val SPEED_WINDOW_MS = 1000L
    private const val SEGMENT_SPEED_DROP_RETRY_RATIO = 0.25
    private val modrinthPath = Regex("/data/[^/]+/versions/[^/]+/[^/]+")
    @OptIn(ExperimentalCoroutinesApi::class)
    private val segmentDispatcher = Dispatchers.IO.limitedParallelism(64)

    fun interface ProgressListener {
        fun onProgress(downloadedBytes: Long, totalBytes: Long)
    }

    interface StatusProgressListener : ProgressListener {
        fun onStatusKey(statusKey: String)
    }

    fun interface CancelChecker {
        fun isCanceled(): Boolean
    }

    @JvmStatic
    @Throws(IOException::class)
    fun suggestFileName(url: String?): String? {
        if (url.isNullOrBlank()) {
            throw IOException("empty url")
        }
        val probe = probeDownload(url)
        var fileName = probe.fileNameHint
        if (fileName.isNullOrBlank()) {
            fileName = DlcDownloadUtil.extractFileNameFromUrl(url)
        }
        return DlcDownloadUtil.sanitizeFileName(fileName)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun download(
        url: String?,
        outputDir: Path?,
        desiredFileName: String?,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
    ): Path {
        if (url.isNullOrBlank()) {
            throw IOException("empty url")
        }
        if (outputDir == null) {
            throw IOException("missing output dir")
        }
        outputDir.createDirectories()
        val probe = probeDownload(url)
        val name = downloadName(desiredFileName, probe.fileNameHint, url)
        return transfer(url, outputDir, name, probe.totalBytes, listener, cancelChecker, probe)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun downloadKnown(
        url: String?,
        outputDir: Path?,
        desiredFileName: String?,
        expectedSize: Long,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
    ): Path {
        if (url.isNullOrBlank()) {
            throw IOException("empty url")
        }
        if (outputDir == null) {
            throw IOException("missing output dir")
        }
        outputDir.createDirectories()
        val name = downloadName(desiredFileName, null, url)
        return transfer(url, outputDir, name, expectedSize.takeIf { it > 0 } ?: -1L, listener, cancelChecker)
    }

    @Throws(IOException::class)
    internal fun downloadRelease(
        url: String,
        outputDir: Path,
        desiredFileName: String,
        expectedSize: Long,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
    ): Path {
        if (expectedSize <= 0 || DlcDownloadUtil.sanitizeFileName(desiredFileName) != desiredFileName) {
            throw IOException("package_mismatch")
        }
        checkSegmentCanceled(cancelChecker)
        val target = outputDir.createDirectories().resolve(desiredFileName)
        val temp = outputDir.resolve("$desiredFileName.part")
        DlcUpdateJournal.beforeSyncWrite(target)
        DlcUpdateJournal.beforeSyncWrite(temp)
        temp.createFile()
        try {
            listener?.onProgress(0L, expectedSize)
            downloadSegmented(url, temp, expectedSize, listener, cancelChecker, release = true)
            checkSegmentCanceled(cancelChecker)
            if (temp.fileSize() != expectedSize) throw IOException("package_mismatch")
            return temp.moveTo(target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.deleteIfExists()
        }
    }

    private fun downloadName(desired: String?, hint: String?, url: String): String {
        val name = desired?.takeUnless { it.isBlank() } ?: hint?.takeUnless { it.isBlank() }
            ?: DlcDownloadUtil.extractFileNameFromUrl(url)
        return DlcDownloadUtil.sanitizeFileName(name)?.takeUnless { it.isBlank() } ?: "download.bin"
    }

    private fun transfer(
        url: String,
        outputDir: Path,
        fileName: String,
        total: Long,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
        probe: DownloadProbe? = null,
    ): Path {
        val target = outputDir.resolve(fileName)
        val temp = outputDir.resolve("$fileName.part")
        DlcUpdateJournal.beforeSyncWrite(target)
        DlcUpdateJournal.beforeSyncWrite(temp)
        val source = if (probe == null) selectSource(url, fileName, total) else Source(url)
        val fallback = source.fallback
        listener?.onProgress(0L, total)
        val range = when {
            total <= 0 || total < DlcConfig.getMinSegmentBytes() || DlcConfig.getMaxSegmentsPerFile() <= 1 ->
                RangeProbe.unsupported(source.url)
            probe != null -> RangeProbe(probe.supportsRanges, source.url)
            else -> probeRangeSupport(source.url)
        }
        fun single(downloadUrl: String) {
            if (fallback != null && !temp.exists()) {
                downloadSingleSwitchAware(downloadUrl, fallback, temp, total, listener, cancelChecker)
            } else {
                val existing = if (temp.exists()) temp.fileSize() else 0L
                downloadSingleWithRetry(downloadUrl, temp, total, existing, listener, cancelChecker)
            }
        }
        if (range.supportsRanges) {
            temp.deleteIfExists()
            try {
                if (fallback == null) {
                    downloadSegmented(range.url, temp, total, listener, cancelChecker)
                } else {
                    downloadSegmentedSwitchAware(range.url, fallback, temp, total, listener, cancelChecker)
                }
            } catch (_: SegmentDownloadException) {
                temp.deleteIfExists()
                single(range.url)
            } catch (ex: IOException) {
                temp.deleteIfExists()
                throw ex
            }
        } else {
            single(source.url)
        }
        if (cancelChecker?.isCanceled() == true) {
            temp.deleteIfExists()
            throw DownloadCanceledException("canceled")
        }
        return temp.moveTo(target, StandardCopyOption.REPLACE_EXISTING)
    }

    @JvmStatic
    fun precheckDownloadSources(candidates: List<DlcDownloadCandidate>?, listener: ProgressListener?) {
    }

    @JvmStatic
    @Throws(DownloadCanceledException::class)
    fun checkCanceled(cancelChecker: CancelChecker?) {
        if (cancelChecker?.isCanceled() == true) {
            throw DownloadCanceledException("canceled")
        }
    }

    private data class Source(val url: String, val fallback: SourceSwitchPlan? = null)
    private data class SourceSwitchPlan(val alternateUrl: String, val timeoutSpeed: Double)

    private fun selectSource(url: String, fileName: String, total: Long): Source {
        val mode = DlcConfig.normalizeDownloadMirrorMode(DlcConfig.getDownloadMirrorMode())
        if (mode == DlcConfig.DOWNLOAD_MIRROR_OFFICIAL_ONLY) return Source(url)
        val mirror = if (DlcDownloadUtil.isLikelyFileName(fileName)) mirrorDownloadUrl(url) else null
        if (mirror == null) {
            if (mode == DlcConfig.DOWNLOAD_MIRROR_MIRROR_ONLY && !isMirrorUrl(url)) {
                throw IOException("mirror download source unavailable")
            }
            return Source(url)
        }
        val speed = total / maxOf(1.0, DlcConfig.getTaskTimeoutMs() / 1000.0)
        return when (mode) {
            DlcConfig.DOWNLOAD_MIRROR_MIRROR_ONLY -> Source(mirror)
            DlcConfig.DOWNLOAD_MIRROR_MIRROR_FIRST -> Source(mirror, SourceSwitchPlan(url, speed))
            DlcConfig.DOWNLOAD_MIRROR_OFFICIAL_FIRST -> Source(url, SourceSwitchPlan(mirror, speed))
            else -> Source(url)
        }
    }

    private fun isMirrorUrl(url: String?): Boolean {
        return try {
            URI.create(url).host.equals(MIRROR_HOST, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private fun mirrorDownloadUrl(url: String): String? {
        return try {
            val uri = URI.create(url)
            val curseForge = uri.host.equals(MEDIAFILEZ_HOST, ignoreCase = true) || uri.host.equals(EDGE_FORGECDN_HOST, ignoreCase = true)
            val modrinth = uri.host.equals(MODRINTH_CDN_HOST, ignoreCase = true) && isModrinthDownloadPath(uri)
            if (!curseForge && !modrinth) {
                null
            } else {
                URI(uri.scheme ?: "https", uri.userInfo, MIRROR_HOST, uri.port, uri.path, uri.query, uri.fragment).toString()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isModrinthDownloadPath(uri: URI?): Boolean {
        val path = uri?.path
        return path != null && modrinthPath.matches(path)
    }

    @Throws(IOException::class)
    private fun downloadSingleSwitchAware(
        url: String,
        switchPlan: SourceSwitchPlan,
        temp: Path,
        knownTotal: Long,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
    ) {
        var info: DownloadInfo? = null
        try {
            info = openDownload(url, 0L)
            if (info.responseCode >= 400) {
                throw IOException("http ${info.responseCode}")
            }
            downloadToFile(info.connection, temp, 0L, knownTotal, listener, cancelChecker, switchPlan)
        } catch (ex: SwitchDownloadSourceException) {
            closeQuietly(info?.connection)
            temp.deleteIfExists()
            downloadSingleWithRetry(ex.targetUrl, temp, knownTotal, 0L, listener, cancelChecker)
        } catch (ex: DownloadCanceledException) {
            throw ex
        } catch (ex: IOException) {
            if (ex is SocketTimeoutException) {
                closeQuietly(info?.connection)
                temp.deleteIfExists()
                downloadSingleWithRetry(switchPlan.alternateUrl, temp, knownTotal, 0L, listener, cancelChecker)
                return
            }
            val existing = if (temp.exists()) temp.fileSize() else 0L
            downloadSingleWithRetry(url, temp, knownTotal, existing, listener, cancelChecker)
        } finally {
            closeQuietly(info?.connection)
        }
    }

    private class SourceWindow(private val plan: SourceSwitchPlan) {
        private var start = System.nanoTime()
        private val deadline = start + TimeUnit.MILLISECONDS.toNanos(MIRROR_COMPARE_WINDOW_MS)
        private var bytes = 0L
        private var peak = 0.0

        fun shouldSwitch(count: Int): Boolean? {
            bytes += count
            val now = System.nanoTime()
            val elapsed = now - start
            if (elapsed >= TimeUnit.MILLISECONDS.toNanos(SPEED_WINDOW_MS) || now >= deadline) {
                peak = maxOf(peak, bytes * 1_000_000_000.0 / elapsed.coerceAtLeast(1L))
                start = now
                bytes = 0L
            }
            return if (now >= deadline) peak < plan.timeoutSpeed else null
        }
    }

    @Throws(IOException::class)
    private fun downloadSegmentedSwitchAware(
        url: String,
        switchPlan: SourceSwitchPlan,
        tempFile: Path,
        totalBytes: Long,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
    ) {
        val initial = try {
            downloadInitialRangeForSourceSwitch(url, switchPlan, tempFile, totalBytes, listener, cancelChecker)
        } catch (ex: IOException) {
            if (ex is SocketTimeoutException) {
                tempFile.deleteIfExists()
                downloadSegmented(switchPlan.alternateUrl, tempFile, totalBytes, listener, cancelChecker)
                return
            }
            throw ex
        }
        if (initial.completed) {
            return
        }
        if (initial.switchSource) {
            tempFile.deleteIfExists()
            downloadSegmented(switchPlan.alternateUrl, tempFile, totalBytes, listener, cancelChecker)
            return
        }
        downloadSegmented(url, tempFile, totalBytes, listener, cancelChecker, initial.downloadedBytes)
    }

    @Throws(IOException::class)
    private fun downloadInitialRangeForSourceSwitch(
        url: String,
        switchPlan: SourceSwitchPlan,
        tempFile: Path,
        totalBytes: Long,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
    ): InitialRangeResult {
        RandomAccessFile(tempFile.toFile(), "rw").use { raf ->
            raf.setLength(totalBytes)
        }
        var connection: HttpURLConnection? = null
        var read = 0L
        try {
            connection = URI.create(url).toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = true
            connection.connectTimeout = DlcConfig.getConnectTimeoutMs()
            connection.readTimeout = DlcConfig.getTaskTimeoutMs()
            connection.setRequestProperty("User-Agent", "DLC-Manager")
            connection.setRequestProperty("Range", "bytes=0-")
            connection.connect()
            if (connection.responseCode != HttpURLConnection.HTTP_PARTIAL) {
                throw IOException("range not supported")
            }
            val window = SourceWindow(switchPlan)
            val buffer = ByteArray(8192)
            connection.inputStream.buffered().use { input ->
                tempFile.outputStream(StandardOpenOption.WRITE).use { output ->
                    while (read < totalBytes) {
                        checkCanceled(cancelChecker)
                        val len = input.read(buffer)
                        if (len < 0) throw IOException("download incomplete")
                        if (len > totalBytes - read) throw IOException("invalid range length")
                        output.write(buffer, 0, len)
                        read += len
                        listener?.onProgress(read, totalBytes)
                        if (read >= totalBytes) break
                        window.shouldSwitch(len)?.let { return InitialRangeResult(read, false, it) }
                    }
                }
            }
            return InitialRangeResult(read, true, false)
        } finally {
            closeQuietly(connection)
        }
    }

    @Throws(IOException::class)
    private fun downloadSingleWithRetry(
        url: String,
        temp: Path,
        knownTotal: Long,
        existing: Long,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
    ) {
        val maxRetry = maxOf(1, DlcConfig.getMaxRetryCount())
        var lastError: IOException? = null
        var offset = maxOf(0L, existing)
        for (attempt in 1..maxRetry) {
            if (cancelChecker?.isCanceled() == true) {
                throw DownloadCanceledException("canceled")
            }
            var info: DownloadInfo? = null
            try {
                info = openDownload(url, offset)
                if (info.responseCode >= 400) {
                    throw IOException("http ${info.responseCode}")
                }
                var total = if (knownTotal > 0) knownTotal else info.totalBytes
                if (offset > 0 && info.responseCode != HttpURLConnection.HTTP_PARTIAL) {
                    offset = 0L
                    temp.deleteIfExists()
                    closeQuietly(info.connection)
                    info = openDownload(url, 0L)
                    if (info.responseCode >= 400) {
                        throw IOException("http ${info.responseCode}")
                    }
                    total = if (knownTotal > 0) knownTotal else info.totalBytes
                }
                downloadToFile(info.connection, temp, offset, total, listener, cancelChecker)
                return
            } catch (ex: DownloadCanceledException) {
                throw ex
            } catch (ex: IOException) {
                lastError = ex
                offset = if (temp.exists()) temp.fileSize() else 0L
            } finally {
                if (info != null) {
                    closeQuietly(info.connection)
                }
            }
        }
        throw lastError ?: IOException("download failed")
    }

    @Throws(IOException::class)
    private fun openDownload(url: String, offset: Long): DownloadInfo {
        val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = DlcConfig.getConnectTimeoutMs()
        connection.readTimeout = DlcConfig.getTaskTimeoutMs()
        connection.setRequestProperty("User-Agent", "DLC-Manager")
        if (offset > 0) {
            connection.setRequestProperty("Range", "bytes=$offset-")
        }
        connection.connect()
        val code = connection.responseCode
        val contentLength = connection.contentLengthLong
        val total = if (contentLength > 0) contentLength + maxOf(0L, offset) else -1L
        return DownloadInfo(connection, code, total)
    }

    private fun downloadToFile(
        connection: HttpURLConnection,
        target: Path,
        offset: Long,
        totalBytes: Long,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
        fallback: SourceSwitchPlan? = null,
    ) {
        val total = if (totalBytes > 0) totalBytes else connection.contentLengthLong
        var read = offset
        listener?.onProgress(read, total)
        connection.inputStream.buffered().use { input ->
            val mode = if (offset > 0) StandardOpenOption.APPEND else StandardOpenOption.TRUNCATE_EXISTING
            target.outputStream(StandardOpenOption.CREATE, StandardOpenOption.WRITE, mode).use { output ->
                val buffer = ByteArray(8192)
                var window = fallback?.let(::SourceWindow)
                while (true) {
                    val len = input.read(buffer)
                    if (len < 0) break
                    checkCanceled(cancelChecker)
                    output.write(buffer, 0, len)
                    read += len
                    listener?.onProgress(read, total)
                    when (window?.shouldSwitch(len)) {
                        true -> throw SwitchDownloadSourceException(checkNotNull(fallback).alternateUrl)
                        false -> window = null
                        null -> Unit
                    }
                }
            }
        }
        if (total > 0 && read < total) throw IOException("download incomplete")
    }

    @Throws(IOException::class)
    private fun probeDownload(url: String): DownloadProbe {
        var total = -1L
        var supportsRange = false
        var fileName: String? = null
        var head: HttpURLConnection? = null
        try {
            head = URI.create(url).toURL().openConnection() as HttpURLConnection
            head.instanceFollowRedirects = true
            head.requestMethod = "HEAD"
            head.connectTimeout = DlcConfig.getConnectTimeoutMs()
            head.readTimeout = DlcConfig.getTaskTimeoutMs()
            head.setRequestProperty("User-Agent", "DLC-Manager")
            head.connect()
            fileName = DlcDownloadHeaderUtil.extractFileNameFromHeaders(head)
            if (fileName.isNullOrBlank()) {
                fileName = DlcDownloadUtil.extractFileNameFromUrl(head.url.toString())
            }
            val len = head.contentLengthLong
            if (len > 0) {
                total = len
            }
            val acceptRanges = head.getHeaderField("Accept-Ranges")
            supportsRange = acceptRanges != null && acceptRanges.lowercase().contains("bytes")
        } catch (_: Exception) {
        } finally {
            closeQuietly(head)
        }
        if (supportsRange && total > 0) {
            return DownloadProbe(total, true, fileName)
        }
        var range: HttpURLConnection? = null
        try {
            range = URI.create(url).toURL().openConnection() as HttpURLConnection
            range.instanceFollowRedirects = true
            range.connectTimeout = DlcConfig.getConnectTimeoutMs()
            range.readTimeout = DlcConfig.getTaskTimeoutMs()
            range.setRequestProperty("User-Agent", "DLC-Manager")
            range.setRequestProperty("Range", "bytes=0-0")
            range.connect()
            val code = range.responseCode
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                supportsRange = true
                val contentRange = range.getHeaderField("Content-Range")
                if (contentRange != null && contentRange.contains("/")) {
                    val parts = contentRange.split("/")
                    val last = parts[parts.size - 1]
                    try {
                        val parsed = last.toLong()
                        if (parsed > 0) {
                            total = parsed
                        }
                    } catch (_: NumberFormatException) {
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            closeQuietly(range)
        }
        return DownloadProbe(total, supportsRange, fileName)
    }

    private fun probeRangeSupport(url: String): RangeProbe {
        val resolved = resolveRedirectTarget(url, 0)
        return probeFinalRangeSupport(resolved)
    }

    private fun resolveRedirectTarget(url: String, redirects: Int): String {
        if (redirects > 8 || url.isBlank()) {
            return url
        }
        var connection: HttpURLConnection? = null
        try {
            connection = URI.create(url).toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = DlcConfig.getConnectTimeoutMs()
            connection.readTimeout = DlcConfig.getTaskTimeoutMs()
            connection.setRequestProperty("User-Agent", "DLC-Manager")
            connection.connect()
            val code = connection.responseCode
            if (!isRedirect(code)) {
                return url
            }
            val location = connection.getHeaderField("Location")
            val redirected = resolveRedirectUrl(url, location)
            closeQuietly(connection)
            connection = null
            return resolveRedirectTarget(redirected, redirects + 1)
        } catch (_: Exception) {
            return url
        } finally {
            closeQuietly(connection)
        }
    }

    private fun probeFinalRangeSupport(url: String): RangeProbe {
        if (url.isBlank()) {
            return RangeProbe.unsupported(url)
        }
        var range: HttpURLConnection? = null
        try {
            range = URI.create(url).toURL().openConnection() as HttpURLConnection
            range.instanceFollowRedirects = false
            range.connectTimeout = DlcConfig.getConnectTimeoutMs()
            range.readTimeout = DlcConfig.getTaskTimeoutMs()
            range.setRequestProperty("User-Agent", "DLC-Manager")
            range.setRequestProperty("Range", "bytes=0-0")
            range.connect()
            val code = range.responseCode
            return if (code == HttpURLConnection.HTTP_PARTIAL) {
                RangeProbe.supported(url)
            } else {
                RangeProbe.unsupported(url)
            }
        } catch (_: Exception) {
            return RangeProbe.unsupported(url)
        } finally {
            closeQuietly(range)
        }
    }

    private fun isRedirect(code: Int): Boolean {
        return code == HttpURLConnection.HTTP_MOVED_PERM
            || code == HttpURLConnection.HTTP_MOVED_TEMP
            || code == HttpURLConnection.HTTP_SEE_OTHER
            || code == 307
            || code == 308
    }

    private fun resolveRedirectUrl(baseUrl: String, location: String?): String {
        if (location.isNullOrBlank()) {
            return baseUrl
        }
        return try {
            URI.create(baseUrl).resolve(location).toString()
        } catch (_: IllegalArgumentException) {
            location
        }
    }

    @Throws(IOException::class)
    private fun downloadSegmented(
        url: String,
        tempFile: Path,
        totalBytes: Long,
        listener: ProgressListener?,
        cancelChecker: CancelChecker?,
        initialDownloadedBytes: Long = 0L,
        release: Boolean = false,
    ) {
        val segments = (totalBytes / DlcConfig.getMinSegmentBytes().coerceAtLeast(1L))
            .coerceIn(1L, DlcConfig.getMaxSegmentsPerFile().toLong()).toInt()
        val segmentSize = totalBytes / segments
        // 不能仅凭远程清单中的大小预先分配磁盘空间。
        if (!release) RandomAccessFile(tempFile.toFile(), "rw").use { it.setLength(totalBytes) }
        val initialRead = initialDownloadedBytes.coerceIn(0L, totalBytes)
        val totalRead = AtomicLong(initialRead)
        val retries = DlcConfig.getMaxRetryCount().coerceAtLeast(1)
        fun download(range: LongRange) {
            downloadRange(url, tempFile, range, retries, cancelChecker, totalBytes.takeIf { release }) { count ->
                listener?.onProgress(totalRead.addAndGet(count.toLong()), totalBytes)
            }
        }
        if (release && segments == 1) return download(0L until totalBytes)
        val ranges = List(segments) { index ->
            val start = index * segmentSize
            val end = if (index == segments - 1) totalBytes else start + segmentSize
            maxOf(start, initialRead) until end
        }.filterNot { it.isEmpty() }
        try {
            ranges.runDownloadWorkers(segments, dispatcher = segmentDispatcher, download = { _, range ->
                download(range)
            }) { _, result ->
                result.getOrThrow()
                true
            }
        } catch (ex: InterruptedException) {
            Thread.currentThread().interrupt()
            throw DownloadCanceledException("download interrupted").also { it.initCause(ex) }
        } catch (ex: DownloadCanceledException) {
            throw ex
        } catch (ex: ReleaseResponseException) {
            if (!ex.rangeIgnored) throw ex
            totalRead.set(0L)
            download(0L until totalBytes)
        } catch (ex: SegmentDownloadException) {
            throw ex
        } catch (ex: Exception) {
            throw SegmentDownloadException("segment failed", ex)
        }
    }

    private inline fun downloadRange(
        url: String,
        tempFile: Path,
        range: LongRange,
        retries: Int,
        cancelChecker: CancelChecker?,
        releaseSize: Long?,
        progress: (Int) -> Unit,
    ) {
        var offset = range.first
        var lastError: IOException? = null
        val buffer = ByteArray(8192)
        repeat(retries) {
            checkSegmentCanceled(cancelChecker)
            var connection: HttpURLConnection? = null
            try {
                connection = URI.create(url).toURL().openConnection() as HttpURLConnection
                val whole = releaseSize != null && offset == 0L && range.last == releaseSize - 1
                connection.instanceFollowRedirects = releaseSize == null
                connection.connectTimeout = DlcConfig.getConnectTimeoutMs()
                connection.readTimeout = if (whole) DlcConfig.getTaskTimeoutMs() else SPEED_WINDOW_MS.toInt()
                connection.setRequestProperty("User-Agent", "DLC-Manager")
                if (releaseSize != null) connection.setRequestProperty("Accept-Encoding", "identity")
                if (!whole) connection.setRequestProperty("Range", "bytes=$offset-${range.last}")
                connection.connect()
                if (releaseSize != null) {
                    connection.validateReleaseResponse(releaseSize, if (whole) null else offset..range.last)
                } else if (connection.responseCode != HttpURLConnection.HTTP_PARTIAL) {
                    throw IOException("range not supported")
                }
                connection.inputStream.buffered().use { input ->
                    RandomAccessFile(tempFile.toFile(), "rw").use { output ->
                        output.seek(offset)
                        val speed = SegmentSpeedTracker()
                        while (offset <= range.last) {
                            val len = input.read(buffer)
                            if (len < 0) throw IOException("download incomplete")
                            if (len > range.last - offset + 1) {
                                if (releaseSize != null) throw ReleaseResponseException("package_mismatch")
                                throw IOException("invalid range length")
                            }
                            checkSegmentCanceled(cancelChecker)
                            output.write(buffer, 0, len)
                            offset += len
                            speed.record(len)
                            progress(len)
                            if (offset > range.last) {
                                if (releaseSize != null && input.read() != -1) throw ReleaseResponseException("package_mismatch")
                                return
                            }
                            if (!whole && speed.shouldRetry()) throw IOException("segment speed dropped")
                        }
                    }
                }
            } catch (ex: DownloadCanceledException) {
                throw ex
            } catch (ex: ReleaseResponseException) {
                throw ex
            } catch (ex: IOException) {
                if (releaseSize != null && offset > range.last) throw ex
                lastError = ex
            } finally {
                closeQuietly(connection)
            }
            if (offset > range.last) return
        }
        throw SegmentDownloadException("segment retry exceeded", lastError)
    }

    private class ReleaseResponseException(message: String, val rangeIgnored: Boolean = false) : IOException(message)

    private fun HttpURLConnection.validateReleaseResponse(size: Long, range: LongRange?) {
        val status = responseCode
        val actual = getHeaderField("Content-Range")
        val length = contentLengthLong
        if (status == HttpURLConnection.HTTP_OK && range != null && actual == null && length == size) {
            throw ReleaseResponseException("range not supported", rangeIgnored = true)
        }
        val expectedStatus = if (range == null) HttpURLConnection.HTTP_OK else HttpURLConnection.HTTP_PARTIAL
        if (status != expectedStatus) throw ReleaseResponseException("HTTP $status")
        val expected = range?.let { "bytes ${it.first}-${it.last}/$size" }
        val bytes = range?.let { it.last - it.first + 1 } ?: size
        if (!actual.equals(expected, ignoreCase = true) || (length != -1L && length != bytes)) {
            throw ReleaseResponseException("package_mismatch")
        }
    }

    private fun checkSegmentCanceled(cancelChecker: CancelChecker?) {
        if (Thread.currentThread().isInterrupted) throw DownloadCanceledException("canceled")
        checkCanceled(cancelChecker)
    }

    private fun closeQuietly(connection: HttpURLConnection?) {
        connection?.disconnect()
    }

    private class SegmentSpeedTracker {
        private var windowStart = System.nanoTime()
        private var windowBytes = 0L
        private var bestSpeed = 0.0

        fun record(bytes: Int) {
            windowBytes += bytes.toLong()
        }

        fun shouldRetry(): Boolean {
            val now = System.nanoTime()
            val elapsed = now - windowStart
            if (elapsed < TimeUnit.MILLISECONDS.toNanos(SPEED_WINDOW_MS)) {
                return false
            }
            val currentSpeed = if (windowBytes <= 0L) 0.0 else windowBytes * 1_000_000_000.0 / maxOf(1L, elapsed)
            val retry = bestSpeed > 0.0 && currentSpeed <= bestSpeed * SEGMENT_SPEED_DROP_RETRY_RATIO
            if (currentSpeed > bestSpeed) {
                bestSpeed = currentSpeed
            }
            windowStart = now
            windowBytes = 0L
            return retry
        }
    }

    private data class InitialRangeResult(
        val downloadedBytes: Long,
        val completed: Boolean,
        val switchSource: Boolean,
    )

    private data class DownloadInfo(
        val connection: HttpURLConnection,
        val responseCode: Int,
        val totalBytes: Long,
    )

    private data class DownloadProbe(
        val totalBytes: Long,
        val supportsRanges: Boolean,
        val fileNameHint: String?,
    )

    private data class RangeProbe(
        val supportsRanges: Boolean,
        val url: String,
    ) {
        companion object {
            fun supported(url: String): RangeProbe = RangeProbe(true, url)

            fun unsupported(url: String): RangeProbe = RangeProbe(false, url)
        }
    }

    class DownloadCanceledException(message: String?) : IOException(message)

    class SegmentDownloadException(message: String?, cause: Throwable?) : IOException(message, cause)

    private class SwitchDownloadSourceException(val targetUrl: String) : IOException("switch download source")
}
