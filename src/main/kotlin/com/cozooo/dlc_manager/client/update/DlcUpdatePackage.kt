package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.client.core.DlcZipUtil
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcDcJsonBridge
import com.cozooo.dlc_manager.core.DlcTmpPaths
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.io.path.exists

class DlcUpdatePackage private constructor(
    val archivePath: Path,
    val name: String,
    val manifest: DlcUpdateManifest,
    private val contentRoot: String?,
) {
    enum class CompatibilityAction { ASK, IGNORE, UPDATE_MANAGER, RESUME }

    var compatibilityAction = CompatibilityAction.ASK
    var backupWorlds: List<String> = emptyList()
        set(value) { field = value.toList() }
    var isRestoreWorldsAfterReapply = false
    var isAllowUninstallPacks = false
    var stagingRoot: Path? = null
        private set

    private var extractionRoot: Path? = null

    fun extractTo(dlcRoot: Path?): Path? {
        if (stagingRoot != null) {
            return stagingRoot
        }
        if (dlcRoot == null) {
            return null
        }
        val stagingBase = DlcTmpPaths.resolve(dlcRoot, "_staging") ?: return null
        val target = try {
            DlcZipUtil.createUniqueDir(stagingBase, name)
        } catch (_: java.io.IOException) {
            return null
        }
        try {
            DlcZipUtil.extractZip(archivePath, target)
        } catch (_: java.io.IOException) {
            DlcZipUtil.deleteRecursive(target)
            return null
        }
        extractionRoot = target
        stagingRoot = if (!contentRoot.isNullOrBlank()) {
            val rootPath = target.resolve(contentRoot).normalize()
            if (rootPath.startsWith(target)) rootPath else target
        } else {
            target
        }
        return stagingRoot
    }

    fun cleanupStaging() {
        val root = extractionRoot ?: stagingRoot ?: return
        DlcZipUtil.deleteRecursive(root)
        extractionRoot = null
        stagingRoot = null
    }

    private class ManifestInfo(
        val manifest: DlcUpdateManifest?,
        contentRoot: String?,
    ) {
        val contentRoot: String = contentRoot ?: ""
    }

    companion object {
        private val GSON: Gson = GsonBuilder().create()

        @JvmStatic
        fun fromZip(zipPath: Path?): DlcUpdatePackage? {
            if (zipPath == null || !zipPath.exists()) {
                return null
            }
            val info = readManifest(zipPath)
            if (info?.manifest == null) {
                return null
            }
            val fileName = zipPath.fileName?.toString() ?: "update"
            val baseName = if (fileName.endsWith(".zip")) fileName.substring(0, fileName.length - 4) else fileName
            return DlcUpdatePackage(zipPath, baseName, info.manifest, info.contentRoot)
        }

        private fun readManifest(zipPath: Path): ManifestInfo? {
            try {
                ZipFile(zipPath.toFile()).use { zipFile ->
                    var entry = zipFile.getEntry("update.dc")
                    if (entry == null) {
                        entry = zipFile.getEntry("./update.dc")
                    }
                    if (entry == null) {
                        entry = zipFile.getEntry("update.json")
                        if (entry == null) {
                            entry = zipFile.getEntry("./update.json")
                        }
                    }
                    if (entry == null) {
                        val entries = zipFile.entries()
                        while (entries.hasMoreElements()) {
                            val candidate = entries.nextElement() ?: continue
                            val name = candidate.name.lowercase(Locale.ROOT)
                            if (name.endsWith("update.dc") || name.endsWith("update.json")) {
                                entry = candidate
                                break
                            }
                        }
                    }
                    if (entry == null) {
                        return null
                    }
                    var entryName = entry.name?.replace('\\', '/') ?: ""
                    if (entryName.startsWith("./")) {
                        entryName = entryName.substring(2)
                    }
                    var root = ""
                    val slash = entryName.lastIndexOf('/')
                    if (slash > 0) {
                        root = entryName.substring(0, slash)
                    }
                    val obj: DcObject?
                    zipFile.getInputStream(entry).use { input ->
                        val text = String(input.readAllBytes(), StandardCharsets.UTF_8)
                        obj = if (DlcDcFormatUtil.isDcName(entryName)) {
                            DlcUpdateDcParser.parse(text)
                        } else {
                            DlcDcJsonBridge.fromGsonObjectOrNull(GSON.fromJson(text, JsonObject::class.java))
                        }
                    }
                    val parsed = obj ?: return null
                    val manifest = DlcUpdateManifest.fromDcObject(parsed)
                    return ManifestInfo(manifest, root)
                }
            } catch (_: Exception) {
                return null
            }
        }


    }
}
