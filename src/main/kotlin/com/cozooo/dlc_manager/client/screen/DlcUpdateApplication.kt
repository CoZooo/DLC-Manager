package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.core.DlcMessageAdapter
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateCoordinator
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateGuard
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry
import com.cozooo.dlc_manager.client.remote.DlcRemoteManager
import com.cozooo.dlc_manager.client.required.DlcRequiredEntry
import com.cozooo.dlc_manager.client.required.DlcRequiredManager
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateApplyResult
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateCheckResult
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.minecraft.client.gui.screens.Screen

internal suspend fun <T> updateIO(work: suspend () -> T): Result<T> = try {
    Result.success(withContext(Dispatchers.IO) { work() })
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}

internal sealed interface UpdateDestination {
    class Missing(val check: UpdateCheckResult, val paths: List<String?>) : UpdateDestination
    class Failed(val result: UpdateApplyResult) : UpdateDestination
    class Required(val result: UpdateApplyResult, val entries: List<DlcRequiredEntry>) : UpdateDestination
    class Remote(val result: UpdateApplyResult, val entries: List<DlcRemoteEntry>) : UpdateDestination
    class Complete(val result: UpdateApplyResult) : UpdateDestination

    fun screen(parent: Screen?): Screen = when (this) {
        is Missing -> DlcUpdateMissingScreen(parent, check, paths)
        is Failed -> DlcUpdateResultScreen(parent, false, DlcMessageAdapter.toFailureComponent(result))
        is Required -> DlcRequiredDownloadScreen(parent, entries, result)
        is Remote -> DlcRemoteDownloadScreen(result.successScreen(parent), entries)
        is Complete -> result.successScreen(parent)
    }

    private fun UpdateApplyResult.successScreen(parent: Screen?): Screen {
        val key = when {
            isPendingUpdate -> "dlc_manager.update.pending_restart"
            isHelperScheduled -> "dlc_manager.update.deferred_restart"
            else -> "dlc_manager.update.success"
        }
        return DlcUpdateResultScreen(parent, true, DlcTextCompat.translatable(key))
    }
}

internal fun Result<UpdateDestination>.resultScreen(parent: Screen?): Screen = fold(
    { it.screen(parent) },
    { DlcUpdateResultScreen(parent, false, DlcTextCompat.literal(it.message ?: "Failed to apply update")) },
)

internal fun UpdateApplyResult.nextDestination(): UpdateDestination {
    if (!isSuccess) return UpdateDestination.Failed(this)
    if (addedRequired) {
        val entries = DlcRequiredManager.collectMissingDownloadsForPrompt()
        if (entries.isNotEmpty()) return UpdateDestination.Required(this, entries)
    }
    if (addedRemote && DlcConfig.isComplementAutoPromptEnabled()) {
        val entries = DlcRemoteManager.collectMissing()
        if (entries.isNotEmpty()) return UpdateDestination.Remote(this, entries)
    }
    return UpdateDestination.Complete(this)
}

internal fun applyClientUpdates(
    packages: List<DlcUpdatePackage?>,
    check: DlcPackUpdateGuard.CheckResult?,
    uninstall: Boolean,
    original: UpdateCheckResult? = null,
    forceMissing: Boolean = false,
    progress: DlcUpdateService.ApplyProgressListener,
): UpdateDestination {
    val session = if (DlcUpdateService.willDefer(packages)) null else {
        DlcPackUpdateCoordinator(DlcPaths.gameDir(), DlcPaths.dlcRoot()).prepareForUpdate(check, uninstall)
    }
    val result = try {
        DlcUpdateService.applyUpdates(packages, forceMissing, progress).also {
            if (it.isSuccess) session?.finishAfterSuccessfulUpdate() else session?.restoreAfterFailedUpdate()
        }
    } catch (error: Exception) {
        try {
            session?.restoreAfterFailedUpdate()
        } catch (restore: Exception) {
            error.addSuppressed(restore)
        }
        throw error
    }
    if (result.isMissing && !forceMissing) {
        return UpdateDestination.Missing(original ?: DlcUpdateService.checkForUpdates(true), result.missingPaths)
    }
    return result.nextDestination()
}
