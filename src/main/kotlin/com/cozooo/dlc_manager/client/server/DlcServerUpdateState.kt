package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.client.update.DlcUpdateMeta

data class DlcServerUpdateState @JvmOverloads constructor(
    @JvmField val baseVersion: String? = null,
    @JvmField val dlcVersion: String? = null,
    @JvmField val rollbackFrom: String? = null,
    @JvmField val modpackUrl: String? = null,
    @JvmField val updateManifestUrl: String? = null,
    @JvmField val history: List<DlcUpdateMeta?> = emptyList(),
    @JvmField val updates: List<DlcServerUpdateInfo?> = emptyList(),
)
