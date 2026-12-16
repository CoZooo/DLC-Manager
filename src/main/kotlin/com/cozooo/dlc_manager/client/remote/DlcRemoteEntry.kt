package com.cozooo.dlc_manager.client.remote

import com.cozooo.dlc_manager.client.download.DlcDownloadSource
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.nio.file.Path
import kotlin.io.path.exists

class DlcRemoteEntry(
    var configPath: Path?,
    val dlcRoot: Path?,
    val baseDir: Path?,
    var fileNameHint: String?,
) : DlcDownloadSource() {
    var isFileNameExplicit = false
    var dlcIdentifier: String? = null
    var type: DlcType? = null
    var isConfigType = false
    var isHidden = false
    var isAllowEnableByAll = false
    var redirectUrl: String? = null
    var isAlarm = false
    private var dependencyNames: List<String> = emptyList()
    private var conflictNames: List<String> = emptyList()
    private var displayNames: Map<String, String> = emptyMap()
    private var tips: Map<String, String> = emptyMap()
    private var alarmTips: Map<String, String> = emptyMap()
    private var remoteDependencies: List<DlcRemoteEntry> = emptyList()

    fun getDependencyNames(): List<String> = dependencyNames

    fun setDependencyNames(dependencyNames: List<String>?) {
        this.dependencyNames = dependencyNames ?: emptyList()
    }

    fun getConflictNames(): List<String> = conflictNames

    fun setConflictNames(conflictNames: List<String>?) {
        this.conflictNames = conflictNames ?: emptyList()
    }

    fun getDisplayNames(): Map<String, String> = displayNames

    fun setDisplayNames(displayNames: Map<String, String>?) {
        this.displayNames = displayNames ?: emptyMap()
    }

    fun getTips(): Map<String, String> = tips

    fun setTips(tips: Map<String, String>?) {
        this.tips = tips ?: emptyMap()
    }

    fun getAlarmTips(): Map<String, String> = alarmTips
    fun setAlarmTips(values: Map<String, String>?) { alarmTips = values ?: emptyMap() }

    fun getRemoteDependencies(): List<DlcRemoteEntry> = remoteDependencies

    fun setRemoteDependencies(remoteDependencies: List<DlcRemoteEntry>?) {
        this.remoteDependencies = remoteDependencies ?: emptyList()
    }

    fun resolveDisplayName(): String {
        if (displayNames.isEmpty()) return fileNameHint.orEmpty()
        val lang = DlcDcConfigIO.normalizeLangKey(DlcPlatformServices.languageCode())
        return displayNames[lang] ?: displayNames["en_us"] ?: displayNames.values.firstOrNull() ?: fileNameHint.orEmpty()
    }

    fun getTargetPath(): Path? {
        if (fileNameHint.isNullOrBlank()) {
            return null
        }
        val safeName = sanitizeFileName(fileNameHint)
        if (safeName.isNullOrBlank()) {
            return null
        }
        targetBaseDir() ?: return null
        return resolveExistingTargetPath(safeName)
    }

    fun resolveTargetPath(fileName: String?): Path? {
        if (fileName.isNullOrBlank()) {
            return null
        }
        val safeName = sanitizeFileName(fileName)
        if (safeName.isNullOrBlank()) {
            return null
        }
        val targetDir = targetBaseDir() ?: return null
        return targetDir.resolve(safeName).normalize()
    }

    fun resolveExistingTargetPath(fileName: String?): Path? {
        val downloaded = resolveTargetPath(fileName)
        if (downloaded != null && downloaded.exists()) return downloaded
        val legacy = if (type == DlcType.DLC_PACK) dlcRoot?.resolve("pack") else baseDir
        val name = fileName?.let { sanitizeFileName(it) }
        if (name.isNullOrBlank()) return downloaded
        val old = legacy?.resolve(name)?.normalize()
        return if (old != null && old.exists()) old else downloaded
    }

    private fun targetBaseDir(): Path? {
        val root = dlcRoot?.toAbsolutePath()?.normalize() ?: return null
        val base = baseDir?.toAbsolutePath()?.normalize() ?: return null
        if (!base.startsWith(root)) return null
        return root.resolve("downloaded/DLCs").resolve(root.relativize(base))
    }

    fun getUniqueKey(): String {
        if (!modrinthVersionId.isNullOrBlank()) {
            return "modrinth:$modrinthVersionId"
        }
        if (!curseforgeFileId.isNullOrBlank()) {
            val prefix = if (curseforgeProjectId.isNullOrBlank()) {
                "curseforge"
            } else {
                "curseforge:$curseforgeProjectId"
            }
            return "$prefix:$curseforgeFileId"
        }
        if (!directUrl.isNullOrBlank()) {
            return "url:$directUrl"
        }
        if (!fileNameHint.isNullOrBlank()) {
            return "file:$fileNameHint"
        }
        return "path:" + (configPath?.toString() ?: "unknown")
    }

    fun getResolvedDependencyNames(): List<String> {
        val names = LinkedHashSet<String>()
        for (name in dependencyNames) {
            if (!name.isNullOrBlank()) {
                names.add(name.trim())
            }
        }
        for (dep in remoteDependencies) {
            val identifier = dep.dlcIdentifier
            if (!identifier.isNullOrBlank()) {
                names.add(identifier.trim())
            }
        }
        return ArrayList(names)
    }

    companion object {
        private fun sanitizeFileName(name: String?): String? {
            val cleaned = DlcDownloadUtil.stripQuery(name) ?: return null
            return cleaned.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        }
    }
}
