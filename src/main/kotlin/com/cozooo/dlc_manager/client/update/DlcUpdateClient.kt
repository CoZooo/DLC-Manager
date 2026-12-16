package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dlc_manager.bootstrap.DlcStartupRequirements
import com.cozooo.dlc_manager.client.DlcClientRuntime
import com.cozooo.dlc_manager.client.screen.DlcPendingUpdateScreen
import com.cozooo.dlc_manager.client.screen.DlcSingleButtonScreen
import com.cozooo.dlc_manager.client.screen.DlcUpdateManagerScreen
import com.cozooo.dlc_manager.client.screen.DlcUpdatePromptScreen
import com.cozooo.dlc_manager.client.screen.DlcUpdateResultScreen
import com.cozooo.dlc_manager.client.screen.updateIO
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import java.io.IOException

object DlcUpdateClient {
    private var pendingProcessed = false

    fun startPendingFromTitle(parent: Screen?): Boolean {
        if (pendingProcessed || DlcStartupRequirements.usesEarlyInstallation()) return false
        val client = Minecraft.getInstance()
        try {
            if (!DlcPendingUpdate.hasPending()) return false
        } catch (error: IOException) {
            pendingProcessed = true
            client.setScreen(DlcUpdateResultScreen(parent, false, DlcTextCompat.literal(error.message.orEmpty())))
            return true
        }
        pendingProcessed = true
        val progress = DlcPendingUpdateScreen(parent)
        client.setScreen(progress)
        DlcClientRuntime.clientTasks.launch {
            val outcome = updateIO { DlcPendingUpdate.process(progress::setStatus, true) }
            if (showPendingResult(parent)) return@launch
            val error = outcome.exceptionOrNull()
            client.setScreen(if (error == null) parent else {
                DlcUpdateResultScreen(parent, false, DlcTextCompat.literal(error.message ?: error.toString()))
            })
        }
        return true
    }

    fun showPendingResult(parent: Screen?): Boolean {
        try {
            val result = DlcPendingUpdate.readResult() ?: return false
            val success = readBoolean(result, "success")
            val restart = readBoolean(result, "restart_required")
            val message = when {
                !success -> {
                    val key = if (result.has("rollback_complete") && !readBoolean(result, "rollback_complete")) {
                        "dlc_manager.update.pending_recovery_failed"
                    } else "dlc_manager.update.pending_failed"
                    DlcTextCompat.translatable(key, result.getString("message").orEmpty())
                }
                restart -> DlcTextCompat.translatable("dlc_manager.update.pending_fabric_restart")
                else -> DlcTextCompat.translatable("dlc_manager.update.success")
            }
            val next = if (success && !restart) {
                DlcSingleButtonScreen(
                    parent, DlcTextCompat.translatable("dlc_manager.update.title"), message, DlcTextCompat.translatable("gui.done"),
                )
            } else DlcUpdateResultScreen(parent, success, message)
            Minecraft.getInstance().setScreen(next)
            DlcPendingUpdate.acknowledgeResult()
            return true
        } catch (_: IOException) {
            return false
        }
    }

    private fun readBoolean(obj: DcObject?, key: String): Boolean = when (val value = obj?.get(key)) {
        is DcBoolean -> value.value()
        is DcString -> value.value().toBoolean()
        else -> false
    }

    fun tryShowFromTitle(parent: Screen?): Boolean {
        val result = DlcUpdateRuntime.pollTitlePromptCandidate() ?: return false
        showPrompt(parent, result, true)
        return true
    }

    fun isPrompted(): Boolean {
        return DlcUpdateRuntime.isPrompted()
    }

    fun markPrompted() {
        DlcUpdateRuntime.markPrompted()
    }

    fun showPrompt(parent: Screen?, result: DlcUpdateService.UpdateCheckResult, allowSkipThisUpdate: Boolean = false) {
        DlcUpdateRuntime.markPrompted()
        Minecraft.getInstance().setScreen(DlcUpdatePromptScreen(parent, result, allowSkipThisUpdate))
    }

    fun openUpdateManager(parent: Screen?) {
        if (!DlcUpdateRuntime.isUpdateManagerEnabled()) {
            return
        }
        Minecraft.getInstance().setScreen(DlcUpdateManagerScreen(parent))
    }
}
