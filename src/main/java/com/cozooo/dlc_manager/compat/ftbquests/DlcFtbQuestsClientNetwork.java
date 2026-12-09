package com.cozooo.dlc_manager.compat.ftbquests;

import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.cozooo.dlc_manager.world.DlcWorldSync;
import dev.architectury.event.events.client.ClientPlayerEvent;
import java.util.concurrent.atomic.AtomicBoolean;

public final class DlcFtbQuestsClientNetwork {
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private DlcFtbQuestsClientNetwork() {
    }

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        DlcFtbQuestsNetwork.registerClientActionReceiver(request -> {
            if (!DlcPlatformServices.isModLoaded("ftbquests")) {
                return;
            }
            DlcFtbQuestsLogic.executeRewardLocally(request);
            DlcFtbQuestsNetwork.sendLocalSnapshotToServer();
        });
        ClientPlayerEvent.CLIENT_PLAYER_JOIN.register(player -> {
            if (DlcPlatformServices.isModLoaded("ftbquests")) {
                DlcFtbQuestsNetwork.sendLocalSnapshotToServer();
            }
        });
        DlcControlEvents.register(new DlcControlEvents.Listener() {
            @Override
            public void onStateChanged(DlcControlEvents.StateChangedEvent event) {
                pushRemoteSnapshotIfNeeded();
            }

            @Override
            public void onApplied(DlcControlEvents.AppliedEvent event) {
                pushRemoteSnapshotIfNeeded();
            }

            @Override
            public void onPresetChanged(DlcControlEvents.PresetChangedEvent event) {
                pushRemoteSnapshotIfNeeded();
            }

            @Override
            public void onReloadTriggered(DlcControlEvents.ReloadTriggeredEvent event) {
                if (event != null && "done".equals(event.getPhase())) {
                    pushRemoteSnapshotIfNeeded();
                }
            }
        });
    }

    private static void pushRemoteSnapshotIfNeeded() {
        if (DlcPlatformServices.isModLoaded("ftbquests") && DlcWorldSync.currentServer() == null) {
            DlcFtbQuestsNetwork.sendLocalSnapshotToServer();
        }
    }
}
