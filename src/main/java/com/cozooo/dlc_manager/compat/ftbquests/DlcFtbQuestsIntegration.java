package com.cozooo.dlc_manager.compat.ftbquests;

import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.mojang.logging.LogUtils;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;

public final class DlcFtbQuestsIntegration {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private DlcFtbQuestsIntegration() {
    }

    public static void register() {
        if (!DlcPlatformServices.isModLoaded("ftbquests")) {
            return;
        }
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        try {
            registerCompat();
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register optional FTB Quests integration", error);
        }
    }

    private static void registerCompat() {
        DlcFtbQuestsCompat.register();
    }
}
