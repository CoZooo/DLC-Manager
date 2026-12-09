package com.cozooo.dlc_manager.compat.ftbquests

import com.cozooo.dlc_manager.core.control.DlcControlEvents
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.world.DlcWorldSync
import dev.architectury.event.events.client.ClientPlayerEvent
import java.util.concurrent.atomic.AtomicBoolean

object DlcFtbQuestsClientNetwork {
    private val REGISTERED = AtomicBoolean(false)

    @JvmStatic
    fun register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return
        }
        DlcFtbQuestsNetwork.registerClientActionReceiver { request ->
            if (!DlcPlatformServices.isModLoaded("ftbquests")) {
                return@registerClientActionReceiver
            }
            DlcFtbQuestsLogic.executeRewardLocally(request)
            DlcFtbQuestsNetwork.sendLocalSnapshotToServer()
        }
        ClientPlayerEvent.CLIENT_PLAYER_JOIN.register {
            if (DlcPlatformServices.isModLoaded("ftbquests")) {
                DlcFtbQuestsNetwork.sendLocalSnapshotToServer()
            }
        }
        DlcControlEvents.register(object : DlcControlEvents.Listener() {
            override fun onStateChanged(event: DlcControlEvents.StateChangedEvent) {
                pushRemoteSnapshotIfNeeded()
            }

            override fun onApplied(event: DlcControlEvents.AppliedEvent) {
                pushRemoteSnapshotIfNeeded()
            }

            override fun onPresetChanged(event: DlcControlEvents.PresetChangedEvent) {
                pushRemoteSnapshotIfNeeded()
            }

            override fun onReloadTriggered(event: DlcControlEvents.ReloadTriggeredEvent) {
                if ("done" == event.getPhase()) {
                    pushRemoteSnapshotIfNeeded()
                }
            }
        })
    }

    private fun pushRemoteSnapshotIfNeeded() {
        if (DlcPlatformServices.isModLoaded("ftbquests") && DlcWorldSync.currentServer() == null) {
            DlcFtbQuestsNetwork.sendLocalSnapshotToServer()
        }
    }
}
