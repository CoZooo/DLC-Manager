package com.cozooo.dlc_manager.client.server

import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.AssetCandidate
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcTmpPaths
import com.cozooo.dlc_manager.core.arrOrNull
import com.cozooo.dlc_manager.core.bool
import com.cozooo.dlc_manager.core.boolOrNull
import com.cozooo.dlc_manager.core.deleteTreeQuietly
import com.cozooo.dlc_manager.core.int
import com.cozooo.dlc_manager.core.objOrNull
import com.cozooo.dlc_manager.core.putIfNotBlank
import com.cozooo.dlc_manager.core.rawStringList
import com.cozooo.dlc_manager.core.stringOrNull
import com.cozooo.dlc_manager.core.toGsonJsonObject
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.inputStream
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.outputStream
import kotlin.io.path.walk

object DlcServerConnection {
    private const val CHUNK_SIZE = 64 * 1024

    class ApplyResponse {
        @JvmField var ok: Boolean = false
        @JvmField var requiresRestart: Boolean = false
        @JvmField var messages: List<String> = emptyList()
    }

    class UpdateResponse {
        @JvmField var ok: Boolean = false
        @JvmField var missing: Boolean = false
        @JvmField var message: String? = null
        @JvmField var missingPaths: List<String> = emptyList()
    }

    class PackListResponse {
        @JvmField var packs: List<DlcServerPackInfo> = emptyList()
        @JvmField var order: List<String> = emptyList()
    }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchServerInfo(entry: DlcServerEntry?, timeoutMs: Int): DlcServerInfo? =
        fetchServerInfo(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchServerInfo(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): DlcServerInfo? =
        nullOnIo { openSession(entry, timeoutMs, playerName, playerUuid).use { it.fetchList() } }

    @JvmStatic
    @Throws(IOException::class)
    fun downloadMissingRemote(entry: DlcServerEntry?, timeoutMs: Int): Boolean =
        downloadMissingRemote(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun downloadMissingRemote(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo { openSession(entry, timeoutMs, playerName, playerUuid).use { isOk(it.remoteDownloadKx()) } }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRemoteMissingList(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): List<DlcServerRemoteItem>? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.remoteListKx()
                if (!hasType(response, "remote_list")) return@nullOnIo null
                response.arrOrNull("items")?.mapNotNull { element ->
                    (element as? JsonObject)?.toRemoteItem()?.takeUnless(::isRemotePresent)
                }.orEmpty()
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRemoteMissingList(entry: DlcServerEntry?, timeoutMs: Int): List<DlcServerRemoteItem>? =
        fetchRemoteMissingList(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    private fun isRemotePresent(item: DlcServerRemoteItem?): Boolean =
        item != null && item.done && item.success

    @JvmStatic
    @Throws(IOException::class)
    fun startRemoteDownload(entry: DlcServerEntry?, timeoutMs: Int, keys: List<String>?, playerName: String?, playerUuid: String?): DlcServerRemoteStatus? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.remoteDownloadStartKx(keys)
                if (!hasType(response, "remote_download_start")) return@nullOnIo null
                response.objOrNull("status")?.let(DlcServerRemoteStatus::fromJson)
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun startRemoteDownload(entry: DlcServerEntry?, timeoutMs: Int, keys: List<String>?): DlcServerRemoteStatus? =
        startRemoteDownload(entry, timeoutMs, keys, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRemoteDownloadStatus(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): DlcServerRemoteStatus? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.remoteDownloadStatusKx()
                if (!hasType(response, "remote_download_status")) return@nullOnIo null
                response.objOrNull("status")?.let(DlcServerRemoteStatus::fromJson)
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRemoteDownloadStatus(entry: DlcServerEntry?, timeoutMs: Int): DlcServerRemoteStatus? =
        fetchRemoteDownloadStatus(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun cancelRemoteDownload(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.remoteDownloadCancelKx()
                hasType(response, "remote_download_cancel") && response.bool("canceled")
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun cancelRemoteDownload(entry: DlcServerEntry?, timeoutMs: Int): Boolean =
        cancelRemoteDownload(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRequiredList(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): List<DlcServerRequiredItem>? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.requiredListKx()
                if (!hasType(response, "required_list")) return@nullOnIo null
                response.arrOrNull("items")?.mapNotNull {
                    (it as? JsonObject)?.let(DlcServerRequiredItem::fromJson)
                }.orEmpty()
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRequiredList(entry: DlcServerEntry?, timeoutMs: Int): List<DlcServerRequiredItem>? =
        fetchRequiredList(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun startRequiredDownload(entry: DlcServerEntry?, timeoutMs: Int, ids: List<String>?, playerName: String?, playerUuid: String?): DlcServerRequiredStatus? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.requiredDownloadStartKx(ids)
                if (!hasType(response, "required_download_start")) return@nullOnIo null
                response.objOrNull("status")?.let(DlcServerRequiredStatus::fromJson)
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun startRequiredDownload(entry: DlcServerEntry?, timeoutMs: Int, ids: List<String>?): DlcServerRequiredStatus? =
        startRequiredDownload(entry, timeoutMs, ids, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRequiredDownloadStatus(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): DlcServerRequiredStatus? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.requiredDownloadStatusKx()
                if (!hasType(response, "required_download_status")) return@nullOnIo null
                response.objOrNull("status")?.let(DlcServerRequiredStatus::fromJson)
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRequiredDownloadStatus(entry: DlcServerEntry?, timeoutMs: Int): DlcServerRequiredStatus? =
        fetchRequiredDownloadStatus(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun cancelRequiredDownload(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.requiredDownloadCancelKx()
                hasType(response, "required_download_cancel") && response.bool("canceled")
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun cancelRequiredDownload(entry: DlcServerEntry?, timeoutMs: Int): Boolean =
        cancelRequiredDownload(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun uninstallRequired(entry: DlcServerEntry?, timeoutMs: Int, ids: List<String>?, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.requiredUninstallKx(ids)
                hasType(response, "required_uninstall") && isOk(response)
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun uninstallRequired(entry: DlcServerEntry?, timeoutMs: Int, ids: List<String>?): Boolean =
        uninstallRequired(entry, timeoutMs, ids, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun applyRequired(entry: DlcServerEntry?, timeoutMs: Int, ids: List<String>?, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.requiredApplyKx(ids)
                hasType(response, "required_apply") && isOk(response)
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun applyRequired(entry: DlcServerEntry?, timeoutMs: Int, ids: List<String>?): Boolean =
        applyRequired(entry, timeoutMs, ids, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun applyChanges(entry: DlcServerEntry?, timeoutMs: Int, items: List<DlcServerItem>?): Boolean {
        val response = applyChangesWithResponse(entry, timeoutMs, items, currentPlayerName(), currentPlayerUuid())
        return response != null && response.ok
    }

    @JvmStatic
    @Throws(IOException::class)
    fun applyChanges(entry: DlcServerEntry?, timeoutMs: Int, items: List<DlcServerItem>?, playerName: String?, playerUuid: String?): Boolean {
        val response = applyChangesWithResponse(entry, timeoutMs, items, playerName, playerUuid)
        return response != null && response.ok
    }

    @JvmStatic
    @Throws(IOException::class)
    fun applyChangesWithResponse(entry: DlcServerEntry?, timeoutMs: Int, items: List<DlcServerItem>?, playerName: String?, playerUuid: String?): ApplyResponse? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                items?.forEach { item -> session.setEnabled(item.id, item.enabled) }
                session.applyWithMessages()
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun applyChangesWithResponse(entry: DlcServerEntry?, timeoutMs: Int, items: List<DlcServerItem>?): ApplyResponse? =
        applyChangesWithResponse(entry, timeoutMs, items, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun restartServer(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                session.serverRestartKx()
                true
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun restartServer(entry: DlcServerEntry?, timeoutMs: Int): Boolean =
        restartServer(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun downloadFile(entry: DlcServerEntry?, timeoutMs: Int, path: String?, target: Path, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo { openSession(entry, timeoutMs, playerName, playerUuid).use { it.downloadFileTo(path, target) } }

    @JvmStatic
    @Throws(IOException::class)
    fun downloadFile(entry: DlcServerEntry?, timeoutMs: Int, path: String?, target: Path): Boolean =
        downloadFile(entry, timeoutMs, path, target, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchUpdates(entry: DlcServerEntry?, timeoutMs: Int): List<DlcServerUpdateInfo>? =
        fetchUpdates(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchUpdates(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): List<DlcServerUpdateInfo>? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.updateListKx()
                if (!hasType(response, "update_list")) return@nullOnIo null
                response.arrOrNull("updates")?.mapNotNull { (it as? JsonObject)?.toServerUpdateInfo() }.orEmpty()
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchUpdateState(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): DlcServerUpdateState? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.updateStateKx()
                if (!hasType(response, "update_state")) return@nullOnIo null
                DlcServerUpdateState(
                    baseVersion = response.stringOrNull("base"),
                    dlcVersion = response.stringOrNull("dlc"),
                    rollbackFrom = response.stringOrNull("rollbackFrom"),
                    modpackUrl = response.stringOrNull("modpackUrl"),
                    updateManifestUrl = response.stringOrNull("updateManifestUrl"),
                    history = response.arrOrNull("history")?.mapNotNull { (it as? JsonObject)?.toUpdateMeta() }.orEmpty(),
                    updates = response.arrOrNull("updates")?.mapNotNull { (it as? JsonObject)?.toServerUpdateInfo() }.orEmpty(),
                )
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchUpdateState(entry: DlcServerEntry?, timeoutMs: Int): DlcServerUpdateState? =
        fetchUpdateState(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun applyUpdate(
        entry: DlcServerEntry?,
        timeoutMs: Int,
        baseOld: String?,
        dlcOld: String?,
        baseNew: String?,
        dlcNew: String?,
        playerName: String?,
        playerUuid: String?,
    ): UpdateResponse? = nullOnIo {
        openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
            readUpdateResponse(session.updateApplyKx(baseOld, dlcOld, baseNew, dlcNew))
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun applyUpdate(entry: DlcServerEntry?, timeoutMs: Int, baseOld: String?, dlcOld: String?, baseNew: String?, dlcNew: String?): UpdateResponse? =
        applyUpdate(entry, timeoutMs, baseOld, dlcOld, baseNew, dlcNew, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun rollbackUpdate(entry: DlcServerEntry?, timeoutMs: Int, targetVersion: String?, playerName: String?, playerUuid: String?): UpdateResponse? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                readUpdateResponse(session.rawRequestKx("update_rollback", buildJsonObject { put("target", targetVersion.orEmpty()) }))
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun rollbackUpdate(entry: DlcServerEntry?, timeoutMs: Int, targetVersion: String?): UpdateResponse? =
        rollbackUpdate(entry, timeoutMs, targetVersion, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun importUpdatePackage(entry: DlcServerEntry?, timeoutMs: Int, source: Path?, playerName: String?, playerUuid: String?): Boolean {
        if (source == null || !source.exists()) return false
        return falseOnIo {
            val config = fetchServerConfig(entry, timeoutMs, playerName, playerUuid)
            var dlcRoot = getDlcRootFromConfig(config).takeUnless { it.isNullOrBlank() } ?: "DLC"
            var normalizedRoot = dlcRoot.replace("\\", "/")
            if (!normalizedRoot.endsWith("/")) normalizedRoot += "/"
            val targetPath = "${normalizedRoot}update/${source.fileName}"
            if (!uploadFile(entry, timeoutMs, targetPath, source, playerName, playerUuid)) return@falseOnIo false
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                isOk(session.rawRequestKx("update_import", buildJsonObject { put("path", targetPath) }))
            }
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun importUpdatePackage(entry: DlcServerEntry?, timeoutMs: Int, source: Path?): Boolean =
        importUpdatePackage(entry, timeoutMs, source, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchPacks(entry: DlcServerEntry?, timeoutMs: Int): List<DlcServerPackInfo>? =
        fetchPackList(entry, timeoutMs)?.packs

    @JvmStatic
    @Throws(IOException::class)
    fun fetchPacks(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): List<DlcServerPackInfo>? =
        fetchPackList(entry, timeoutMs, playerName, playerUuid)?.packs

    @JvmStatic
    @Throws(IOException::class)
    fun fetchPackList(entry: DlcServerEntry?, timeoutMs: Int): PackListResponse? =
        fetchPackList(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchPackList(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): PackListResponse? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val response = session.packListKx()
                if (!hasType(response, "pack_list")) return@nullOnIo null
                PackListResponse().apply {
                    packs = response.arrOrNull("packs")?.mapNotNull {
                        (it as? JsonObject)?.let(DlcServerPackInfo::fromJson)
                    }.orEmpty()
                    order = response.rawStringList("order")
                }
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun savePackOrder(entry: DlcServerEntry?, timeoutMs: Int, order: List<String>?): UpdateResponse? =
        savePackOrder(entry, timeoutMs, order, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun savePackOrder(entry: DlcServerEntry?, timeoutMs: Int, order: List<String>?, playerName: String?, playerUuid: String?): UpdateResponse? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                readUpdateResponse(session.packOrderKx(order))
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun installPack(entry: DlcServerEntry?, timeoutMs: Int, archivePath: String?): UpdateResponse? =
        packAction(entry, timeoutMs, "pack_install", archivePath, null, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun startPackApply(entry: DlcServerEntry?, timeoutMs: Int, order: List<String>?, uninstallIdentifiers: List<String>?, installArchives: List<String>?): DlcServerPackApplyStatus? =
        startPackApply(entry, timeoutMs, order, uninstallIdentifiers, installArchives, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun startPackApply(
        entry: DlcServerEntry?,
        timeoutMs: Int,
        order: List<String>?,
        uninstallIdentifiers: List<String>?,
        installArchives: List<String>?,
        playerName: String?,
        playerUuid: String?,
    ): DlcServerPackApplyStatus? = packRequest(entry, timeoutMs, playerName, playerUuid) {
        packApplyStartKx(order, uninstallIdentifiers, installArchives)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchPackApplyStatus(entry: DlcServerEntry?, timeoutMs: Int): DlcServerPackApplyStatus? =
        fetchPackApplyStatus(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchPackApplyStatus(
        entry: DlcServerEntry?,
        timeoutMs: Int,
        playerName: String?,
        playerUuid: String?,
    ): DlcServerPackApplyStatus? = packRequest(entry, timeoutMs, playerName, playerUuid, DlcServerSession::packApplyStatusKx)

    @JvmStatic
    @Throws(IOException::class)
    fun pausePackApply(entry: DlcServerEntry?, timeoutMs: Int): DlcServerPackApplyStatus? =
        pausePackApply(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun pausePackApply(
        entry: DlcServerEntry?,
        timeoutMs: Int,
        playerName: String?,
        playerUuid: String?,
    ): DlcServerPackApplyStatus? = packRequest(entry, timeoutMs, playerName, playerUuid, DlcServerSession::packApplyPauseKx)

    @JvmStatic
    @Throws(IOException::class)
    fun resumePackApply(entry: DlcServerEntry?, timeoutMs: Int): DlcServerPackApplyStatus? =
        resumePackApply(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun resumePackApply(
        entry: DlcServerEntry?,
        timeoutMs: Int,
        playerName: String?,
        playerUuid: String?,
    ): DlcServerPackApplyStatus? = packRequest(entry, timeoutMs, playerName, playerUuid, DlcServerSession::packApplyResumeKx)

    @JvmStatic
    @Throws(IOException::class)
    fun cancelPackApply(entry: DlcServerEntry?, timeoutMs: Int): DlcServerPackApplyStatus? =
        cancelPackApply(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun cancelPackApply(
        entry: DlcServerEntry?,
        timeoutMs: Int,
        playerName: String?,
        playerUuid: String?,
    ): DlcServerPackApplyStatus? = packRequest(entry, timeoutMs, playerName, playerUuid, DlcServerSession::packApplyCancelKx)

    private inline fun packRequest(
        entry: DlcServerEntry?,
        timeoutMs: Int,
        playerName: String?,
        playerUuid: String?,
        request: DlcServerSession.() -> JsonObject,
    ): DlcServerPackApplyStatus? = nullOnIo {
        openSession(entry, timeoutMs, playerName, playerUuid).use { readPackApplyStatus(it.request()) }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun uninstallPack(entry: DlcServerEntry?, timeoutMs: Int, identifier: String?): UpdateResponse? =
        packAction(entry, timeoutMs, "pack_uninstall", null, identifier, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun deletePack(entry: DlcServerEntry?, timeoutMs: Int, archivePath: String?): UpdateResponse? =
        packAction(entry, timeoutMs, "pack_delete", archivePath, null, currentPlayerName(), currentPlayerUuid())

    @Throws(IOException::class)
    private fun packAction(
        entry: DlcServerEntry?,
        timeoutMs: Int,
        type: String,
        archivePath: String?,
        identifier: String?,
        playerName: String?,
        playerUuid: String?,
    ): UpdateResponse? = nullOnIo {
        openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
            val req = buildJsonObject {
                putIfNotBlank("archivePath", archivePath)
                putIfNotBlank("identifier", identifier)
            }
            readUpdateResponse(session.rawRequestKx(type, req))
        }
    }

    private fun readPackApplyStatus(response: JsonObject): DlcServerPackApplyStatus? {
        response.objOrNull("status")?.let { return DlcServerPackApplyStatus.fromJson(it) }
        if (response.stringOrNull("type") == "pack_apply_status") return DlcServerPackApplyStatus.fromJson(response)
        return null
    }

    @JvmStatic
    @Throws(IOException::class)
    fun importPackPackage(entry: DlcServerEntry?, timeoutMs: Int, source: Path?, playerName: String?, playerUuid: String?): Boolean {
        if (source == null || !source.exists()) return false
        return falseOnIo {
            val config = fetchServerConfig(entry, timeoutMs, playerName, playerUuid)
            var dlcRoot = getDlcRootFromConfig(config).takeUnless { it.isNullOrBlank() } ?: "DLC"
            var normalizedRoot = dlcRoot.replace("\\", "/")
            if (!normalizedRoot.endsWith("/")) normalizedRoot += "/"
            var name = source.fileName?.toString() ?: "pack.zip"
            if (!name.lowercase().endsWith(".zip")) name += ".zip"
            val targetPath = "${normalizedRoot}pack/$name"
            if (!uploadFile(entry, timeoutMs, targetPath, source, playerName, playerUuid)) return@falseOnIo false
            importPackPackagePath(entry, timeoutMs, targetPath, playerName, playerUuid)
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun importPackPackage(entry: DlcServerEntry?, timeoutMs: Int, source: Path?): Boolean =
        importPackPackage(entry, timeoutMs, source, currentPlayerName(), currentPlayerUuid())

    @Throws(IOException::class)
    private fun importPackPackagePath(entry: DlcServerEntry?, timeoutMs: Int, targetPath: String, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                isOk(session.rawRequestKx("pack_import", buildJsonObject { put("path", targetPath) }))
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun importPackPackageFromUrl(entry: DlcServerEntry?, timeoutMs: Int, url: String?, fileName: String?): Boolean =
        importPackPackageFromUrl(entry, timeoutMs, url, fileName, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun importPackPackageFromUrl(entry: DlcServerEntry?, timeoutMs: Int, url: String?, fileName: String?, playerName: String?, playerUuid: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val req = buildJsonObject {
                    put("url", url)
                    putIfNotBlank("fileName", fileName)
                }
                isOk(session.rawRequestKx("pack_import_url", req))
            }
        }
    }

    internal fun importRelease(entry: DlcServerEntry?, timeoutMs: Int, asset: AssetCandidate): Boolean =
        openSession(entry, timeoutMs, currentPlayerName(), currentPlayerUuid()).use { it.importRelease(asset) }

    @JvmStatic
    @Throws(IOException::class)
    fun importUpdatePackageFromUrl(entry: DlcServerEntry?, timeoutMs: Int, url: String?, fileName: String?, playerName: String?, playerUuid: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val req = buildJsonObject {
                    put("url", url)
                    putIfNotBlank("fileName", fileName)
                }
                isOk(session.rawRequestKx("update_import_url", req))
            }
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun importUpdatePackageFromUrl(entry: DlcServerEntry?, timeoutMs: Int, url: String?, fileName: String?): Boolean =
        importUpdatePackageFromUrl(entry, timeoutMs, url, fileName, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun applyUpdates(entry: DlcServerEntry?, timeoutMs: Int): Boolean =
        applyUpdates(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun applyUpdates(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { isOk(it.rawRequestKx("update_apply", null)) }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun push(entry: DlcServerEntry?, timeoutMs: Int, targets: List<String>?, mode: String?, playerName: String?, playerUuid: String?): Boolean =
        push(entry, timeoutMs, targets, null, mode, playerName, playerUuid)

    @JvmStatic
    @Throws(IOException::class)
    fun push(entry: DlcServerEntry?, timeoutMs: Int, targets: List<String>?, mode: String?): Boolean =
        push(entry, timeoutMs, targets, mode, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun push(entry: DlcServerEntry?, timeoutMs: Int, targets: List<String>?, files: List<String>?, mode: String?, playerName: String?, playerUuid: String?): Boolean {
        if (entry == null) return false
        val zipPath = buildPushZip(targets, files) ?: return false
        val transferId = UUID.randomUUID().toString()
        try {
            return falseOnIo {
                openSession(entry, timeoutMs, playerName, playerUuid).use { it.pushZip(transferId, mode, targets, files, zipPath) }
            }
        } finally {
            zipPath.deleteTreeQuietly()
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun push(entry: DlcServerEntry?, timeoutMs: Int, targets: List<String>?, files: List<String>?, mode: String?): Boolean =
        push(entry, timeoutMs, targets, files, mode, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun listFiles(entry: DlcServerEntry?, timeoutMs: Int, path: String?, playerName: String?, playerUuid: String?): List<DlcServerFileEntry>? =
        nullOnIo { openSession(entry, timeoutMs, playerName, playerUuid).use { it.listFiles(path) } }

    @JvmStatic
    @Throws(IOException::class)
    fun listFiles(entry: DlcServerEntry?, timeoutMs: Int, path: String?): List<DlcServerFileEntry>? =
        listFiles(entry, timeoutMs, path, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun deleteFile(entry: DlcServerEntry?, timeoutMs: Int, path: String?, playerName: String?, playerUuid: String?): Boolean =
        falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use {
                it.deleteFile(path)
                true
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun deleteFile(entry: DlcServerEntry?, timeoutMs: Int, path: String?): Boolean =
        deleteFile(entry, timeoutMs, path, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun uploadFile(entry: DlcServerEntry?, timeoutMs: Int, targetPath: String?, source: Path?, playerName: String?, playerUuid: String?): Boolean {
        if (source == null || !source.exists()) return false
        return falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use {
                it.uploadFile(targetPath, source)
                true
            }
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun uploadFile(entry: DlcServerEntry?, timeoutMs: Int, targetPath: String?, source: Path?): Boolean =
        uploadFile(entry, timeoutMs, targetPath, source, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRconConfig(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): DlcServerRconConfig? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val resp = session.rconGetKx()
                if (!isOk(resp)) return@nullOnIo null
                DlcServerRconConfig().apply {
                    host = resp.stringOrNull("host")
                    port = resp.int("port")
                    password = resp.stringOrNull("password")
                }
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRconConfig(entry: DlcServerEntry?, timeoutMs: Int): DlcServerRconConfig? =
        fetchRconConfig(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRconInfo(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): DlcServerRconInfo? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val resp = session.rconInfoKx()
                if (!isOk(resp)) return@nullOnIo null
                DlcServerRconInfo(
                    enabled = resp.bool("enabled"),
                    port = resp.int("port", default = 25575),
                    passwordSet = resp.bool("passwordSet"),
                )
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchRconInfo(entry: DlcServerEntry?, timeoutMs: Int): DlcServerRconInfo? =
        fetchRconInfo(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun saveRconConfig(entry: DlcServerEntry?, timeoutMs: Int, config: DlcServerRconConfig?, playerName: String?, playerUuid: String?): Boolean {
        if (config == null) return false
        return falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                isOk(session.rconSetKx(config.host.orEmpty(), config.port, config.password.orEmpty()))
            }
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun saveRconConfig(entry: DlcServerEntry?, timeoutMs: Int, config: DlcServerRconConfig?): Boolean =
        saveRconConfig(entry, timeoutMs, config, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun execRcon(entry: DlcServerEntry?, timeoutMs: Int, command: String?, playerName: String?, playerUuid: String?): String? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                val resp = session.rconExecKx(command.orEmpty())
                resp.stringOrNull("message") ?: if (resp.bool("ok")) "ok" else null
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun execRcon(entry: DlcServerEntry?, timeoutMs: Int, command: String?): String? =
        execRcon(entry, timeoutMs, command, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun fetchServerConfig(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): com.google.gson.JsonObject? =
        nullOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                session.configGetKx().objOrNull("config")?.toGsonJsonObject()
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun fetchServerConfig(entry: DlcServerEntry?, timeoutMs: Int): com.google.gson.JsonObject? =
        fetchServerConfig(entry, timeoutMs, currentPlayerName(), currentPlayerUuid())

    @JvmStatic
    @Throws(IOException::class)
    fun saveServerConfig(entry: DlcServerEntry?, timeoutMs: Int, config: com.google.gson.JsonObject?, playerName: String?, playerUuid: String?): Boolean {
        if (config == null) return false
        return falseOnIo {
            openSession(entry, timeoutMs, playerName, playerUuid).use { session ->
                session.configSet(config)
                true
            }
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun saveServerConfig(entry: DlcServerEntry?, timeoutMs: Int, config: com.google.gson.JsonObject?): Boolean =
        saveServerConfig(entry, timeoutMs, config, currentPlayerName(), currentPlayerUuid())

    @Throws(IOException::class)
    private fun openSession(entry: DlcServerEntry?, timeoutMs: Int, playerName: String?, playerUuid: String?): DlcServerSession {
        val actualEntry = entry ?: throw IOException("missing server entry")
        return DlcServerSession.connect(
            actualEntry.host,
            actualEntry.port,
            actualEntry.password,
            timeoutMs,
            DlcPlatformServices.languageCode(),
            playerName,
            playerUuid,
        )
    }

    private inline fun <T> nullOnIo(block: () -> T): T? =
        try {
            block()
        } catch (_: IOException) {
            null
        }

    private inline fun falseOnIo(block: () -> Boolean): Boolean =
        try {
            block()
        } catch (_: IOException) {
            false
        }

    private fun hasType(response: JsonObject?, type: String): Boolean =
        response?.stringOrNull("type") == type

    private fun isOk(response: JsonObject?): Boolean =
        response?.bool("ok") == true

    private fun readUpdateResponse(response: JsonObject?): UpdateResponse? {
        if (response == null) return null
        return UpdateResponse().apply {
            ok = isOk(response)
            missing = response.boolOrNull("missing") == true
            message = response.stringOrNull("message")
            missingPaths = response.rawStringList("missing")
        }
    }

    private fun currentPlayerName(): String? = DlcPlatformServices.playerName()

    private fun currentPlayerUuid(): String? = DlcPlatformServices.playerUuid()

    private fun getDlcRootFromConfig(config: com.google.gson.JsonObject?): String? {
        if (config == null) return ""
        val pathsEl = config.entrySet().firstOrNull { (k, _) -> k.equals("paths", ignoreCase = true) }?.value
        val paths = if (pathsEl != null && pathsEl.isJsonObject) pathsEl.asJsonObject else return ""
        val dlcRootEl = paths.entrySet().firstOrNull { (k, _) -> k.equals("dlcRoot", ignoreCase = true) }?.value
        return if (dlcRootEl != null && dlcRootEl.isJsonPrimitive) dlcRootEl.asString else ""
    }

    @Throws(IOException::class)
    private fun buildPushZip(targets: List<String>?, files: List<String>?): Path? {
        val hasTargets = !targets.isNullOrEmpty()
        val hasFiles = !files.isNullOrEmpty()
        if (!hasTargets && !hasFiles) return null
        val includeAll = hasTargets && targets.any { it.equals("all", ignoreCase = true) }
        val includeDlc = includeAll || (hasTargets && targets.any { it.equals("dlc", ignoreCase = true) })
        val includeConfig = includeAll || (hasTargets && targets.any { it.equals("config", ignoreCase = true) })
        val dlcRoot = DlcConfig.getDlcRoot()
        val configDir = DlcPlatformServices.configDir().resolve("dlc_manager")
        val gameDir = DlcPaths.gameDir()
        val tempDir = DlcTmpPaths.resolve(dlcRoot, "server_ops") ?: return null
        tempDir.createDirectories()
        val zipPath = tempDir.resolve("push_${System.currentTimeMillis()}.zip")
        ZipOutputStream(zipPath.outputStream()).use { out ->
            if (includeDlc && dlcRoot.exists()) zipDirectory(dlcRoot, out, "dlc/", DlcTmpPaths.TMP_DIR)
            if (includeConfig && configDir.exists()) zipDirectory(configDir, out, "config/", null)
            if (hasFiles && gameDir.exists()) zipSelectedFiles(gameDir, files, out, "root/")
        }
        return zipPath
    }

    @OptIn(ExperimentalPathApi::class)
    @Throws(IOException::class)
    private fun zipDirectory(root: Path, out: ZipOutputStream, prefix: String, skipDirName: String?) {
        for (path in root.walk()) {
            try {
                if (path.isDirectory()) continue
                val relative = root.relativize(path)
                val relativeText = relative.invariantSeparatorsPathString
                if (relativeText.isBlank()) continue
                if (skipDirName != null && relative.nameCount > 0) {
                    val first = relative.getName(0).toString()
                    if (skipDirName.equals(first, ignoreCase = true) ||
                        DlcTmpPaths.TMP_DIR.equals(first, ignoreCase = true) ||
                        DlcTmpPaths.LEGACY_TMP_DIR.equals(first, ignoreCase = true)
                    ) {
                        continue
                    }
                }
                val entry = ZipEntry(prefix + relativeText)
                out.putNextEntry(entry)
                path.inputStream().use { it.copyTo(out, CHUNK_SIZE) }
                out.closeEntry()
            } catch (_: IOException) {
            }
        }
    }

    @Throws(IOException::class)
    private fun zipSelectedFiles(root: Path, files: List<String>?, out: ZipOutputStream, prefix: String) {
        if (files.isNullOrEmpty()) return
        for (raw in files) {
            if (raw.isBlank()) continue
            val target = root.resolve(raw).normalize()
            if (!target.startsWith(root) || !target.exists()) continue
            if (target.isDirectory()) {
                zipDirectory(target, out, "$prefix${root.relativize(target).invariantSeparatorsPathString}/", null)
                continue
            }
            zipFile(root, target, out, prefix)
        }
    }

    @Throws(IOException::class)
    private fun zipFile(root: Path, file: Path, out: ZipOutputStream, prefix: String) {
        val relative = root.relativize(file).invariantSeparatorsPathString
        if (relative.isBlank()) return
        out.putNextEntry(ZipEntry(prefix + relative))
        file.inputStream().use { it.copyTo(out, CHUNK_SIZE) }
        out.closeEntry()
    }
}
