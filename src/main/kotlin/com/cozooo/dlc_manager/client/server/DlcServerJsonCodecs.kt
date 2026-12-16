package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.client.update.DlcUpdateMeta
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.int
import com.cozooo.dlc_manager.core.long
import com.cozooo.dlc_manager.core.objOrNull
import com.cozooo.dlc_manager.core.putIfNotNull
import com.cozooo.dlc_manager.core.putStringMap
import com.cozooo.dlc_manager.core.putStrings
import com.cozooo.dlc_manager.core.rawStringList
import com.cozooo.dlc_manager.core.stringMap
import com.cozooo.dlc_manager.core.stringOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun DlcServerRemoteItem.toJson(): JsonObject = buildJsonObject {
    putIfNotNull("key", key)
    putIfNotNull("name", name)
    putIfNotNull("type", type)
    putIfNotNull("folder", folder)
    put("hidden", hidden)
    putStringMap("displayNames", displayNames)
    putStringMap("tips", tips)
    put("totalBytes", totalBytes)
    put("downloadedBytes", downloadedBytes)
    put("done", done)
    put("success", success)
    putIfNotNull("error", error)
}

internal fun JsonObject.toRemoteItem(): DlcServerRemoteItem = DlcServerRemoteItem().apply {
    key = stringOrNull("key")
    name = stringOrNull("name")
    type = stringOrNull("type")
    folder = stringOrNull("folder")
    hidden = bool("hidden")
    displayNames = stringMap("displayNames")
    tips = stringMap("tips")
    totalBytes = long("totalBytes")
    downloadedBytes = long("downloadedBytes")
    done = bool("done")
    success = bool("success")
    error = stringOrNull("error")
}

internal fun DlcServerFileEntry.toJson(): JsonObject = buildJsonObject {
    putIfNotNull("name", name)
    put("dir", dir)
    put("size", size)
    put("modified", modified)
}

internal fun JsonObject.toServerFileEntry(): DlcServerFileEntry = DlcServerFileEntry().apply {
    name = stringOrNull("name")
    dir = bool("dir")
    size = long("size")
    modified = long("modified")
}

internal fun DlcServerUpdateInfo.toJson(): JsonObject = buildJsonObject {
    putIfNotNull("name", name)
    putIfNotNull("baseOld", baseOld)
    putIfNotNull("baseNew", baseNew)
    putIfNotNull("dlcOld", dlcOld)
    putIfNotNull("dlcNew", dlcNew)
    put("hidden", hidden)
    changelog?.let { putStringMap("changelog", it) }
}

internal fun JsonObject.toServerUpdateInfo(): DlcServerUpdateInfo = DlcServerUpdateInfo().apply {
    name = stringOrNull("name")
    baseOld = stringOrNull("baseOld")
    baseNew = stringOrNull("baseNew")
    dlcOld = stringOrNull("dlcOld")
    dlcNew = stringOrNull("dlcNew")
    hidden = bool("hidden")
    if (objOrNull("changelog") != null) changelog = stringMap("changelog").toMutableMap()
}

internal fun DlcUpdateMeta.toHistoryJson(): JsonObject = buildJsonObject {
    putIfNotNull("dlcOld", dlcOld)
    putIfNotNull("dlcNew", dlcNew)
    putIfNotNull("baseOld", baseOld)
    putIfNotNull("baseNew", baseNew)
    putIfNotNull("timestamp", timestamp)
    put("hidden", hidden)
    putStringMap("changelog", changelog)
    putStrings("restorePaths", restorePaths)
    putStrings("createdPaths", createdPaths)
}

internal fun JsonObject.toUpdateMeta(): DlcUpdateMeta = DlcUpdateMeta().apply {
    dlcOld = stringOrNull("dlcOld")
    dlcNew = stringOrNull("dlcNew")
    baseOld = stringOrNull("baseOld")
    baseNew = stringOrNull("baseNew")
    timestamp = stringOrNull("timestamp")
    hidden = bool("hidden")
    setChangelog(stringMap("changelog"))
    restorePaths.addAll(rawStringList("restorePaths"))
    createdPaths.addAll(rawStringList("createdPaths"))
}
