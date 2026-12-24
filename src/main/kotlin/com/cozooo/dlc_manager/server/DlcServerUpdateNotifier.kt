package com.cozooo.dlc_manager.server

import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.cozooo.dlc_manager.world.DlcWorldSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import net.minecraft.server.level.ServerPlayer

object DlcServerUpdateNotifier {
    private sealed interface CheckState {
        object Idle : CheckState
        object Checking : CheckState
        data class Checked(val result: DlcSelfUpdateService.SelfUpdateResult) : CheckState
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val state = MutableStateFlow<CheckState>(CheckState.Idle)

    fun onPlayerJoin(player: ServerPlayer?) {
        if (!DlcConfig.isServerSupportOnServer() || player == null || !DlcConfig.isSelfUpdateAutoCheckOn()) return
        val server = DlcWorldSync.currentServer() ?: return
        if (!server.isDedicatedServer || !DlcWorldSync.hasOperatorPermission(player)) return
        when (val current = state.value) {
            is CheckState.Checked -> sendIfUpdate(player, current.result)
            CheckState.Checking -> Unit
            CheckState.Idle -> {
                if (!state.compareAndSet(CheckState.Idle, CheckState.Checking)) {
                    (state.value as? CheckState.Checked)?.let { sendIfUpdate(player, it.result) }
                    return
                }
                scope.launch {
                    val result = DlcSelfUpdateService.checkForUpdate()
                    state.value = CheckState.Checked(result)
                    if (result.hasUpdate && DlcWorldSync.currentServer() === server) {
                        server.execute { sendIfUpdate(player, result) }
                    }
                }
            }
        }
    }

    private fun sendIfUpdate(player: ServerPlayer, result: DlcSelfUpdateService.SelfUpdateResult) {
        if (!result.hasUpdate || player.hasDisconnected()) return
        val current = result.currentVersion ?: ""
        val latest = result.latestVersion ?: ""
        DlcWorldSync.sendPlayerMessage(player, DlcTextCompat.translatable("dlc_manager.server.self_update_available", current, latest))
    }
}
