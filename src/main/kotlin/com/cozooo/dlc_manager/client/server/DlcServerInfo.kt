package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.ReleaseApi

data class DlcServerInfo @JvmOverloads constructor(
    @JvmField val baseVersion: String? = null,
    @JvmField val dlcVersion: String? = null,
    @JvmField val mcVersion: String? = null,
    @JvmField val loaderName: String? = null,
    @JvmField val items: List<DlcServerItem> = emptyList(),
    @JvmField val presets: List<DlcServerPresetItem> = emptyList(),
    @JvmField val redirects: List<DlcServerRedirectItem> = emptyList(),
    @JvmField val remoteMissing: Int = 0,
    @JvmField val requiredMissing: Int = 0,
    @JvmField val hasRequired: Boolean = false,
    @JvmField val hasTaczMod: Boolean = false,
    @JvmField val modpackUrl: String? = null,
    @JvmField val updateGitRepo: String? = null,
    @JvmField val releaseApi: ReleaseApi = ReleaseApi(),
)
