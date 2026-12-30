package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.ReleaseApi
import com.cozooo.dlc_manager.client.update.DlcUpdateMeta
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject

data class DlcServerUpdateState @JvmOverloads constructor(
    @JvmField val baseVersion: String? = null,
    @JvmField val dlcVersion: String? = null,
    @JvmField val rollbackFrom: String? = null,
    @JvmField val modpackUrl: String? = null,
    @JvmField val updateGitRepo: String? = null,
    @JvmField val history: List<DlcUpdateMeta?> = emptyList(),
    @JvmField val updates: List<DlcServerUpdateInfo?> = emptyList(),
    @JvmField val releaseApi: ReleaseApi = ReleaseApi(),
)

internal fun JsonObject.toReleaseApi(): ReleaseApi =
    ReleaseApi(stringOrNull("updateGitApi"), stringOrNull("updateGitApiPath"))
