package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.download.DlcDownloadSource
import com.cozooo.dlc_manager.client.download.DlcSharedService
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

internal class DlcDownloadBatch<T : DlcDownloadSource>(
    private val targets: List<T>,
    private val prefix: String,
    private val displayName: (T) -> String,
) : DlcSharedService.BatchProgressListener<T>, DlcSharedService.SourceSwitchChecker<T>, DlcSharedService.CancelChecker {
    private class Item {
        @Volatile var progress = 0.0
        val started = MutableStateFlow<Long?>(null)
        val switching = MutableStateFlow(false)
    }

    private val items = targets.associateWith { Item() }
    private val active = MutableStateFlow<T?>(null)
    private val cancel = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)
    private val failure = MutableStateFlow<String?>(null)
    val parallel = DlcConfig.getMaxConcurrentDownloads() > 1
    val current get() = active.value
    val status get() = message.value
    val error get() = failure.value
    val progress get() = if (items.isEmpty()) 0.0 else items.values.sumOf { it.progress } / items.size

    operator fun contains(entry: T) = entry in items

    fun progress(entry: T?) = items[entry]?.progress ?: 0.0

    fun requestCancel() {
        cancel.value = true
    }

    override fun isCanceled() = cancel.value

    fun canSwitch(entry: T?): Boolean {
        val item = items[entry] ?: return false
        val start = item.started.value ?: return false
        return !isCanceled() && entry?.hasMultipleSources == true && !item.switching.value &&
            item.progress < 1.0 && System.nanoTime() - start >= 20_000_000_000L
    }

    fun requestSwitch(entry: T) {
        items[entry]?.switching?.value = true
    }

    override fun isSwitchRequested(entry: T?) = items[entry]?.switching?.value == true

    override fun clearSwitchRequest(entry: T?) {
        items[entry]?.switching?.value = false
    }

    override fun onEntryStart(entry: T?, index: Int, total: Int) {
        if (!parallel) active.value = entry
        onEntryStatus(entry, null, index, total)
    }

    override fun onEntryStatus(entry: T?, statusKey: String?, completed: Int, total: Int) {
        message.value = when {
            statusKey == "selecting_source" -> DlcTextCompat.translatable("$prefix.selecting_source")
            parallel || entry == null -> DlcTextCompat.translatable("$prefix.downloading_multi")
            else -> DlcTextCompat.translatable("$prefix.downloading", displayName(entry), completed + 1, total)
        }.string
    }

    override fun onEntryAttemptStart(entry: T?, attemptId: Int, index: Int, total: Int) {
        val item = items[entry] ?: return
        item.progress = 0.0
        item.started.value = System.nanoTime()
    }

    override fun onEntryProgress(entry: T?, downloadedBytes: Long, totalBytes: Long) {
        if (totalBytes > 0) items[entry]?.progress = (downloadedBytes.toDouble() / totalBytes).coerceIn(0.0, 1.0)
    }

    override fun onEntrySuccess(entry: T?, fileName: String?, completed: Int, total: Int) {
        items[entry]?.progress = 1.0
    }

    override fun onEntryFailure(entry: T?, error: Throwable?, completed: Int, total: Int) {
        failure.value = DlcTextCompat.translatable("$prefix.error", error?.message.orEmpty()).string
    }

    override fun onEntryComplete(entry: T?) {
        items[entry]?.started?.value = null
        clearSwitchRequest(entry)
    }

    suspend fun run(downloader: DlcSharedService.EntryDownloader<T>): Boolean {
        val result = try {
            DlcSharedService.downloadBatch(targets, this, this, this, downloader)
        } catch (error: CancellationException) {
            throw error
        } catch (_: InterruptedException) {
            requestCancel()
            null
        } catch (error: Exception) {
            onEntryFailure(null, error, 0, targets.size)
            return false
        } finally {
            active.value = null
        }
        if (isCanceled() || result == null || (result.success < result.total && result.errors.isEmpty())) {
            message.value = DlcTextCompat.translatable("$prefix.canceled").string
            return false
        }
        if (result.errors.isNotEmpty()) return false
        failure.value = null
        return true
    }
}
