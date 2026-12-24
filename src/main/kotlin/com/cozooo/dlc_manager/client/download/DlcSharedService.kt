package com.cozooo.dlc_manager.client.download

import com.cozooo.dlc_manager.core.DlcConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.deleteIfExists
import kotlin.io.path.fileSize
import kotlin.io.path.moveTo

object DlcSharedService {
    @JvmRecord
    data class CatalogResponse(val statusCode: Int, val body: String)

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun catalogRequest(endpoint: String, body: String?, apiKey: String?): CatalogResponse {
        if (Thread.interrupted()) throw InterruptedException()
        val connection = URI.create(endpoint).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = DlcConfig.getConnectTimeoutMs()
            connection.readTimeout = DlcConfig.getTaskTimeoutMs()
            connection.setRequestProperty("User-Agent", "DLC-Manager")
            if (!apiKey.isNullOrBlank()) connection.setRequestProperty("x-api-key", apiKey)
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", "application/json")
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status !in 200..299) return CatalogResponse(status, "")
            return CatalogResponse(status, connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
        } finally {
            connection.disconnect()
        }
    }

    fun interface ProgressListener {
        fun onProgress(downloadedBytes: Long, totalBytes: Long)

        fun onStatusKey(statusKey: String) {}
    }

    interface AttemptProgressListener : ProgressListener {
        fun onAttemptStart(attemptId: Int)
    }

    fun interface CancelChecker {
        fun isCanceled(): Boolean
    }

    interface SourceSwitchChecker<T> {
        fun isSwitchRequested(entry: T?): Boolean = false
        fun clearSwitchRequest(entry: T?) {}
    }

    interface BatchProgressListener<T> {
        fun onEntryStart(entry: T?, index: Int, total: Int) {}
        fun onEntryAttemptStart(entry: T?, attemptId: Int, index: Int, total: Int) {}
        fun onEntryProgress(entry: T?, downloadedBytes: Long, totalBytes: Long) {}
        fun onEntryStatus(entry: T?, statusKey: String?, completed: Int, total: Int) {}
        fun onEntrySuccess(entry: T?, fileName: String?, completed: Int, total: Int) {}
        fun onEntryFailure(entry: T?, error: Throwable?, completed: Int, total: Int) {}
        fun onEntryComplete(entry: T?) {}
    }

    fun interface EntryDownloader<T> {
        @Throws(IOException::class, InterruptedException::class)
        fun downloadOne(
            entry: T,
            listener: ProgressListener?,
            cancelChecker: CancelChecker?,
            switchChecker: SourceSwitchChecker<T>?,
        ): String
    }

    class EntryError<T>(
        @JvmField val entry: T?,
        @JvmField val error: Throwable?,
    )

    class BatchResult<T>(
        @JvmField val total: Int,
        @JvmField val success: Int,
        errors: List<EntryError<T>>?,
    ) {
        @JvmField val errors: List<EntryError<T>> = errors?.toList() ?: emptyList()
    }

    internal class DownloadInfo(val fileName: String?, val totalBytes: Long, val contentMd5: String?)

    private class DownloadSwitchException(message: String?) : IOException(message)

    class DownloadCanceledException(message: String?) : IOException(message)

    @JvmStatic
    @Throws(InterruptedException::class)
    fun <T> downloadAll(
        entries: List<T>?,
        listener: BatchProgressListener<T>?,
        cancelChecker: CancelChecker?,
        switchChecker: SourceSwitchChecker<T>?,
        downloader: EntryDownloader<T>,
    ): BatchResult<T> = blockingDownload {
        downloadBatch(entries.orEmpty().filterNotNull(), listener, cancelChecker, switchChecker, downloader)
    }

    internal suspend fun <T> downloadBatch(
        targets: List<T>,
        listener: BatchProgressListener<T>?,
        cancelChecker: CancelChecker?,
        switchChecker: SourceSwitchChecker<T>?,
        downloader: EntryDownloader<T>,
    ): BatchResult<T> = withContext(Dispatchers.IO) {
        val total = targets.size
        if (total == 0) {
            return@withContext BatchResult(0, 0, emptyList())
        }
        val completed = AtomicInteger()
        val first = runDownloadBatch(targets, total, completed, listener, cancelChecker, switchChecker, downloader)
        val errors = if (first.isEmpty() || cancelChecker?.isCanceled() == true) first else {
            val retry = first.mapNotNull { it.entry }
            runDownloadBatch<T>(retry, total, completed, listener, cancelChecker, switchChecker, downloader)
        }
        BatchResult(total, completed.get(), errors)
    }

    private suspend fun <T> runDownloadBatch(
        pending: List<T>,
        total: Int,
        completed: AtomicInteger,
        listener: BatchProgressListener<T>?,
        cancelChecker: CancelChecker?,
        switchChecker: SourceSwitchChecker<T>?,
        downloader: EntryDownloader<T>,
    ): List<EntryError<T>> {
        val errors = ArrayList<EntryError<T>>()
        if (pending.isEmpty() || cancelChecker?.isCanceled() == true) {
            return errors
        }
        val maxConcurrentDownloads = maxOf(1, DlcConfig.getMaxConcurrentDownloads())
        if (maxConcurrentDownloads <= 1) {
            for (entry in pending) {
                if (cancelChecker?.isCanceled() == true) {
                    break
                }
                listener?.onEntryStart(entry, completed.get(), total)
                try {
                    val fileName = downloader.downloadOne(entry, BatchEntryProgress(listener, entry, completed, total), cancelChecker, switchChecker)
                    val done = completed.incrementAndGet()
                    listener?.onEntrySuccess(entry, fileName, done, total)
                } catch (_: DownloadCanceledException) {
                    break
                } catch (e: Exception) {
                    errors.add(EntryError(entry, e))
                    listener?.onEntryFailure(entry, e, completed.get(), total)
                } finally {
                    listener?.onEntryComplete(entry)
                }
            }
            return errors
        }
        pending.awaitDownloadWorkers(
            parallelism = maxConcurrentDownloads,
            canceled = cancelChecker?.let { it::isCanceled },
            download = { _, entry ->
                listener?.onEntryStart(entry, completed.get(), total)
                try {
                    downloader.downloadOne(entry, BatchEntryProgress(listener, entry, completed, total), cancelChecker, switchChecker)
                } finally {
                    listener?.onEntryComplete(entry)
                }
            },
        ) { index, result ->
            val entry = pending[index]
            result.fold(
                onSuccess = { fileName ->
                    val done = completed.incrementAndGet()
                    listener?.onEntrySuccess(entry, fileName, done, total)
                },
                onFailure = { error ->
                    if (error is DownloadCanceledException) return@awaitDownloadWorkers false
                    errors.add(EntryError(entry, error))
                    listener?.onEntryFailure(entry, error, completed.get(), total)
                },
            )
            true
        }
        return errors
    }

    internal fun <T : DlcDownloadSource> downloadWithRetry(
        entry: T,
        listener: ProgressListener?,
        cancel: CancelChecker?,
        switch: SourceSwitchChecker<T>?,
        download: (DlcDownloadCandidate, CancelChecker) -> String,
    ): String {
        val resolver = entry.resolver()
        val stop = CancelChecker { cancel?.isCanceled() == true || switch?.isSwitchRequested(entry) == true }
        var lastError: IOException? = null
        var attemptId = 0
        for (candidate in resolver.candidates()) {
            val limit = DlcConfig.getMaxRetryCount().coerceAtLeast(1)
            for (attempt in 1..limit) {
                try {
                    checkCanceled(cancel)
                    attemptId++
                    (listener as? AttemptProgressListener)?.onAttemptStart(attemptId)
                    return download(candidate, stop)
                } catch (error: IOException) {
                    val failure = when {
                        error is DlcDownloadService.DownloadCanceledException -> {
                            if (switch?.isSwitchRequested(entry) != true) throw DownloadCanceledException("canceled")
                            DownloadSwitchException("switch")
                        }
                        error is DownloadCanceledException -> throw error
                        error.cause is DownloadCanceledException -> throw error.cause as DownloadCanceledException
                        else -> error
                    }
                    lastError = failure
                    val switching = failure is DownloadSwitchException || failure.cause is DownloadSwitchException
                    if (switching) switch?.clearSwitchRequest(entry)
                    val nextSource = switching || failure is DlcDownloadService.SegmentDownloadException
                    if (nextSource || attempt == limit) listener?.onProgress(0L, 1L)
                    if (nextSource) break
                }
            }
        }
        checkCanceled(cancel)
        if (attemptId > 0) listener?.onProgress(0L, 1L)
        throw lastError ?: resolver.lastError() ?: IOException("missing download url")
    }

    internal fun probe(candidate: DlcDownloadCandidate, name: String?): DownloadInfo? {
        if (!candidate.direct && DlcDownloadUtil.isLikelyFileName(name)) return null
        val connection = URI.create(candidate.url).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = DlcConfig.getConnectTimeoutMs().coerceAtLeast(1)
            connection.readTimeout = DlcConfig.getTaskTimeoutMs().coerceAtLeast(1)
            connection.setRequestProperty("User-Agent", "DLC-Manager")
            connection.connect()
            val name = DlcDownloadHeaderUtil.extractFileNameFromHeaders(connection)?.takeIf(String::isNotBlank)
                ?: DlcDownloadUtil.extractFileNameFromUrl(connection.url.toString())
            connection.responseCode
            return DownloadInfo(name, connection.contentLengthLong, connection.getHeaderField("Content-MD5"))
        } finally {
            try {
                connection.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun ProgressListener.toDownloadProgress(): DlcDownloadService.ProgressListener {
        return object : DlcDownloadService.StatusProgressListener {
            override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
                this@toDownloadProgress.onProgress(downloadedBytes, totalBytes)
            }

            override fun onStatusKey(statusKey: String) {
                this@toDownloadProgress.onStatusKey(statusKey)
            }
        }
    }

    internal fun checkCanceled(cancelChecker: CancelChecker?) {
        if (cancelChecker?.isCanceled() == true) {
            throw DownloadCanceledException("canceled")
        }
    }

    internal fun downloadCandidate(
        candidate: DlcDownloadCandidate,
        target: Path,
        fileName: String,
        shouldProbe: Boolean,
        listener: ProgressListener?,
        cancelChecker: CancelChecker,
    ): Path {
        val progress = listener?.toDownloadProgress()
        val cancel = DlcDownloadService.CancelChecker { cancelChecker.isCanceled() }
        val downloaded = if (shouldProbe) {
            DlcDownloadService.download(candidate.url, target.parent, fileName, progress, cancel)
        } else {
            DlcDownloadService.downloadKnown(candidate.url, target.parent, fileName, candidate.expectedSize, progress, cancel)
        }
        return if (downloaded == target) downloaded else downloaded.moveTo(target, overwrite = true)
    }

    internal fun verifyDownloadedFile(file: Path?, candidate: DlcDownloadCandidate?, info: DownloadInfo?, cancelChecker: CancelChecker?) {
        checkCanceled(cancelChecker)
        if (file == null || candidate == null) {
            return
        }
        if (candidate.hashType != null && !candidate.hashValue.isNullOrBlank()) {
            val actual = DlcDownloadUtil.computeHashHex(file, mapHashAlgorithm(candidate.hashType))
            if (actual == null || !actual.equals(DlcDownloadUtil.normalizeHash(candidate.hashValue), ignoreCase = true)) {
                file.deleteIfExists()
                throw IOException("hash mismatch")
            }
            return
        }
        if (info != null && !info.contentMd5.isNullOrBlank()) {
            val expected = DlcDownloadUtil.normalizeHash(info.contentMd5)
            if (!DlcDownloadUtil.matchesContentMd5(file, expected)) {
                file.deleteIfExists()
                throw IOException("hash mismatch")
            }
            return
        }
        var expectedSize = candidate.expectedSize
        if (expectedSize <= 0 && info != null && info.totalBytes > 0) {
            expectedSize = info.totalBytes
        }
        if (expectedSize > 0 && file.fileSize() != expectedSize) {
            file.deleteIfExists()
            throw IOException("size mismatch")
        }
    }

    private fun mapHashAlgorithm(hashType: String?): String? {
        return when (hashType?.lowercase(Locale.ROOT)) {
            null -> null
            "sha1", "sha-1" -> "SHA-1"
            "sha256", "sha-256" -> "SHA-256"
            "sha512", "sha-512" -> "SHA-512"
            "md5" -> "MD5"
            else -> hashType
        }
    }

    private class BatchEntryProgress<T>(
        private val listener: BatchProgressListener<T>?,
        private val entry: T?,
        private val completed: AtomicInteger,
        private val total: Int,
    ) : AttemptProgressListener {
        override fun onAttemptStart(attemptId: Int) {
            listener?.onEntryAttemptStart(entry, attemptId, completed.get(), total)
        }

        override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
            listener?.onEntryProgress(entry, downloadedBytes, totalBytes)
        }

        override fun onStatusKey(statusKey: String) {
            listener?.onEntryStatus(entry, statusKey, completed.get(), total)
        }
    }
}
