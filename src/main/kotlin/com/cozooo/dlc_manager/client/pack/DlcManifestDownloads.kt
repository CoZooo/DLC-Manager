package com.cozooo.dlc_manager.client.pack

import com.cozooo.dlc_manager.client.download.runDownloadWorkers
import com.cozooo.dlc_manager.core.DlcConfig

internal fun <T> List<T>.downloadInOrder(
    finishAll: Boolean,
    download: (Int, T) -> DlcPackInstallPlan.FileEntry,
): List<DlcPackInstallPlan.FileEntry> {
    val results = arrayOfNulls<Result<DlcPackInstallPlan.FileEntry>>(size)
    var next = 0
    runDownloadWorkers(DlcConfig.getMaxConcurrentDownloads(), download = download) { index, result ->
        results[index] = result
        if (!finishAll) {
            while (next < size && results[next] != null) {
                results[next++]?.getOrThrow()
            }
        }
        true
    }
    return results.map { checkNotNull(it).getOrThrow() }
}
