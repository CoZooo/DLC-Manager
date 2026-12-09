package com.cozooo.dlc_manager.compat.ftbquests

import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.mojang.logging.LogUtils
import java.util.concurrent.atomic.AtomicBoolean

object DlcFtbQuestsIntegration {
    private val LOGGER = LogUtils.getLogger()
    private val REGISTERED = AtomicBoolean(false)

    @JvmStatic
    fun register() {
        if (!DlcPlatformServices.isModLoaded("ftbquests")) {
            return
        }
        if (!REGISTERED.compareAndSet(false, true)) {
            return
        }
        try {
            registerCompat()
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register optional FTB Quests integration", error)
        }
    }

    private fun registerCompat() {
        DlcFtbQuestsCompat.register()
    }
}
