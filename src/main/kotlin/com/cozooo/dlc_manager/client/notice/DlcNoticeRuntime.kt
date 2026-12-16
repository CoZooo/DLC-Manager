package com.cozooo.dlc_manager.client.notice

import com.cozooo.dlc_manager.client.notice.DlcNoticeConfig.ShowFrequency

object DlcNoticeRuntime {
    private var shownOnGameLaunch = false
    private var shownOnManagerOpen = false
    private var shownOnceInSession = false

    @JvmStatic
    fun resetSessionState() {
        shownOnGameLaunch = false
        shownOnManagerOpen = false
        shownOnceInSession = false
    }

    private fun automaticNotice() = forceNoticeConfig()?.takeUnless { it.isNeverShow() }

    @JvmStatic
    fun consumeTitleNoticeConfig(): DlcNoticeConfig? {
        val config = automaticNotice() ?: return null
        if (shownOnGameLaunch || config.showFrequency != ShowFrequency.PER_LAUNCH_GAME) return null
        shownOnGameLaunch = true
        return config
    }

    @JvmStatic
    fun consumeManagerNoticeConfig(): DlcNoticeConfig? {
        val config = automaticNotice() ?: return null
        return when (config.showFrequency) {
            ShowFrequency.PER_LAUNCH_GAME -> null
            ShowFrequency.PER_LAUNCH_MANAGER -> config
            ShowFrequency.PER_GAME_SESSION -> config.takeUnless { shownOnManagerOpen }?.also { shownOnManagerOpen = true }
            ShowFrequency.ONCE -> config.takeUnless { shownOnceInSession }?.also {
                shownOnceInSession = true
                it.persistNeverShow(true)
            }
        }
    }

    @JvmStatic
    fun forceNoticeConfig(): DlcNoticeConfig? = DlcNoticeConfig.load().takeIf { it.isNoticeEnabled() }

    @JvmStatic
    fun isNoticeEnabled(): Boolean {
        return DlcNoticeConfig.load().isNoticeEnabled()
    }
}
