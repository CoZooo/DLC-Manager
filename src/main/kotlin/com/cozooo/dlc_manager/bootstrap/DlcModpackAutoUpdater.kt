package com.cozooo.dlc_manager.bootstrap

import com.cozooo.dlc_manager.client.download.blockingDownload
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.DownloadResult
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateVersion
import com.cozooo.dlc_manager.core.DlcConfig
import kotlinx.coroutines.CancellationException

object DlcModpackAutoUpdater {
    fun runIfConfigured(server: Boolean, output: (String) -> Unit): Boolean {
        if (!DlcConfig.isModpackAutoUpdateOn() && !DlcConfig.isModpackForceUpdateOn()) return false
        return try {
            blockingDownload { awaitIfConfigured(server, output) }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            output("Modpack auto-update check failed: ${error.message ?: error.javaClass.simpleName}")
            false
        }
    }

    suspend fun awaitIfConfigured(server: Boolean, output: (String) -> Unit): Boolean {
        if (!DlcConfig.isModpackAutoUpdateOn() && !DlcConfig.isModpackForceUpdateOn()) return false
        val side = if (server) DlcPackReleaseUpdateService.Side.SERVER else DlcPackReleaseUpdateService.Side.CLIENT
        val root = DlcConfig.getDlcRoot()
        val version = DlcUpdateVersion.load(root)
        val currentBase = version.base ?: "1.0.0"
        val currentDlc = version.dlc?.takeIf { it.isNotBlank() }
        val result = try {
            DlcPackReleaseUpdateService.checkForUpdates(
                DlcConfig.getModpackUrl(),
                DlcConfig.getUpdateGitRepoUrl(),
                currentBase,
                currentDlc,
                side,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (exception: Exception) {
            output("Modpack auto-update check failed: ${exception.message ?: exception.javaClass.simpleName}")
            return false
        }
        if (!result.error.isNullOrBlank()) {
            output("Modpack auto-update check failed: ${result.error}")
            return false
        }
        if (!result.hasUpdate) return false
        if (result.steps.isEmpty() || !result.canDownload) {
            output("Modpack update skipped because no complete downloadable update chain is available")
            return false
        }
        output(if (result.currentDlcPresent) {
            "Modpack update available: ${result.currentBase}+${result.currentDlc} -> ${result.downloadBase}+${result.downloadDlc}"
        } else {
            "Modpack update available: ${result.currentBase} -> ${result.downloadBase}"
        })
        when (val downloaded = DlcPackReleaseUpdateService.downloadPackages(result, side)) {
            DownloadResult.Success -> Unit
            DownloadResult.Canceled -> {
                output("Modpack auto-update download failed: canceled")
                return false
            }
            is DownloadResult.Failed -> {
                output("Modpack auto-update download failed: ${downloaded.message}")
                return false
            }
        }
        val local = DlcUpdateService.checkForUpdates(true)
        if (!local.hasUpdates()) {
            output("Modpack auto-update package was downloaded but could not be applied")
            return false
        }
        val applied = DlcUpdateService.applyUpdates(local.updates, false)
        if (!applied.isSuccess) {
            output("Modpack auto-update apply failed: ${applied.message ?: "failed"}")
            return false
        }
        output(if (applied.isPendingUpdate) "Modpack update scheduled; restart is required" else "Modpack auto-update completed")
        return true
    }
}
