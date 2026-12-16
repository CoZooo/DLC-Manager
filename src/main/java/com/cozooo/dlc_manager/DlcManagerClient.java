package com.cozooo.dlc_manager;

import com.cozooo.dlc_manager.client.DlcClientBridgeImpl;
import com.cozooo.dlc_manager.client.DlcClientEvents;
import com.cozooo.dlc_manager.client.screen.DlcConfigScreen;
import com.cozooo.dlc_manager.client.update.DlcUpdateService;
import com.cozooo.dlc_manager.compat.ftbquests.DlcFtbQuestsClientNetwork;
import dev.architectury.event.events.client.ClientLifecycleEvent;
import dev.architectury.platform.Platform;
//? if >=26.1 {
//import dev.architectury.platform.client.ConfigurationScreenRegistry;
//?}

public class DlcManagerClient {
    public static void init() {
        DlcClientBridgeImpl.register();
        DlcFtbQuestsClientNetwork.register();
        ClientLifecycleEvent.CLIENT_SETUP.register(client -> {
            registerConfigScreen();
            initializeClient();
        });
    }

    private static void initializeClient() {
        DlcUpdateService.ensureUpdateDir();
        DlcClientEvents.register();
    }

    private static void registerConfigScreen() {
        //? if >=26.1 {
        //ConfigurationScreenRegistry.register(Platform.getMod(DlcManager.MOD_ID), DlcConfigScreen::new);
        //?} else {
        Platform.getMod(DlcManager.MOD_ID).registerConfigurationScreen(DlcConfigScreen::new);
        //?}
    }
}
