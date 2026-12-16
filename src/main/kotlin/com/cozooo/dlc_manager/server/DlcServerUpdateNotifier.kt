package com.cozooo.dlc_manager.server

import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.platform.DlcTextCompat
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
        try {
            if (!invokeBoolean(player, "hasPermissions", 2)) return
            val server = invoke(player, "getServer") ?: return
            if (!invokeBoolean(server, "isDedicatedServer")) return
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
                        if (result.hasUpdate) {
                            try {
                                invoke(server, "execute", Runnable { sendIfUpdate(player, result) })
                            } catch (_: ReflectiveOperationException) {
                            }
                        }
                    }
                }
            }
        } catch (_: ReflectiveOperationException) {
        }
    }

    private fun sendIfUpdate(player: ServerPlayer, result: DlcSelfUpdateService.SelfUpdateResult) {
        if (!result.hasUpdate) return
        val current = result.currentVersion ?: ""
        val latest = result.latestVersion ?: ""
        try {
            invoke(player, "sendSystemMessage", DlcTextCompat.translatable("dlc_manager.server.self_update_available", current, latest))
        } catch (_: ReflectiveOperationException) {
        }
    }

    private fun invoke(target: Any, name: String, vararg args: Any): Any? {
        for (method in target.javaClass.methods) {
            if (method.name != name || method.parameterCount != args.size) continue
            try {
                return method.invoke(target, *args)
            } catch (_: IllegalArgumentException) {
            }
        }
        throw NoSuchMethodException(name)
    }

    private fun invokeBoolean(target: Any, name: String, vararg args: Any): Boolean = invoke(target, name, *args) as? Boolean ?: false
}
