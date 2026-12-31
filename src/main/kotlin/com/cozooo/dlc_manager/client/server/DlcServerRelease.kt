package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.AssetCandidate
import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.long
import com.cozooo.dlc_manager.core.putIfNotBlank
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URI

internal fun DlcServerSession.importRelease(asset: AssetCandidate): Boolean {
    val reply = rawRequestKx("update_import_release", asset.toReleaseRequest())
    if (reply.stringOrNull("message") == "package_mismatch") throw IOException("package_mismatch")
    return reply.bool("ok")
}

internal fun AssetCandidate.toReleaseRequest() = buildJsonObject {
    put("url", url)
    put("size", size)
    put("sha256", sha256)
    put("platform", version.platform)
    putIfNotBlank("version", version.base)
    putIfNotBlank("version_new", version.baseNew)
    putIfNotBlank("dlc", version.dlcOld)
    putIfNotBlank("dlc_new", version.dlcNew)
}

internal fun JsonObject.releaseAsset(): AssetCandidate {
    val uri = URI.create(requireNotNull(stringOrNull("url")))
    require(uri.scheme?.lowercase() in setOf("http", "https") && uri.host != null && uri.userInfo == null)
    val version = DlcUpdateManifest.VersionInfo(
        requireNotNull(stringOrNull("platform")),
        requireNotNull(stringOrNull("version")), requireNotNull(stringOrNull("version_new")),
        stringOrNull("dlc"), stringOrNull("dlc_new"),
    )
    return AssetCandidate(uri.toASCIIString(), long("size"), requireNotNull(stringOrNull("sha256")), version)
}
