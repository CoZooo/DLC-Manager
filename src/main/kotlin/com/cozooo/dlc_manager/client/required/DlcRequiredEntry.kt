package com.cozooo.dlc_manager.client.required

import com.cozooo.dlc_manager.client.download.DlcDownloadSource
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcResourceHistory
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile

class DlcRequiredEntry(
    val configPath: Path?,
    val requiredDir: Path?,
) : DlcDownloadSource() {
    val baseName = configPath?.fileName?.toString().orEmpty().let { if (it.endsWith(".dc", true)) it.dropLast(3) else it }
    private var identifier = baseName
    var isUnzip = false
    var resolvedFileName: String? = null
    var requiredFileName: String? = null
        set(value) {
            if (value.isNullOrBlank()) return
            field = value
            if (resolvedFileName.isNullOrBlank()) resolvedFileName = value
        }
    private val dependencies = mutableListOf<DlcRequiredDependency>()
    val dlcRoot get() = requiredDir?.parent
    val downloadDir get() = dlcRoot?.resolve("downloaded/required")
    val historyKey get() = DlcResourceHistory.key(configPath?.let(DlcResourceHistory::relativePath).orEmpty(), identifier)

    fun shouldUnzip(fileName: String?) = isUnzip && fileName?.endsWith(".zip", true) == true

    fun resolveInstallationTargets(fileName: String?): List<Path> {
        if (fileName.isNullOrBlank()) return emptyList()
        val result = mutableListOf<Path>()
        for (part in appliedTargetRaw.orEmpty().split(',')) {
            val value = part.trim().replace('\\', '/')
            if (value.isEmpty()) continue
            var path = DlcPaths.parsePathLenient(value) ?: continue
            if (!path.isAbsolute) path = DlcPaths.gameDir().resolve(path)
            path = path.normalize()
            val name = path.fileName?.toString().orEmpty()
            val directory = value.endsWith('/') || value == "." || value == ".." || value.endsWith("/.") || value.endsWith("/..") ||
                !path.isRegularFile() && !name.contains('.')
            result.add(if (shouldUnzip(fileName) || !directory) path else path.resolve(fileName))
        }
        return result
    }

    fun resolveDownloadPath(fileName: String?): Path? {
        val directory = downloadDir ?: return null
        if (fileName.isNullOrBlank()) return null
        val path = directory.resolve(fileName).normalize()
        return if (path.startsWith(directory.normalize())) path else null
    }

    fun getIdentifier(): String = identifier

    fun setIdentifier(identifier: String?) {
        if (!identifier.isNullOrBlank()) {
            this.identifier = identifier
        }
    }

    fun getDependencies(): MutableList<DlcRequiredDependency> = dependencies

    fun addDependency(dependency: DlcRequiredDependency?) {
        if (dependency != null) {
            dependencies.add(dependency)
        }
    }

    fun resolveRequiredPath(fileName: String?): Path? {
        if (requiredDir == null || fileName.isNullOrBlank()) {
            return null
        }
        val downloaded = resolveDownloadPath(fileName)
        if (downloaded != null && downloaded.exists()) return downloaded
        val local = requiredDir.resolve(fileName).normalize()
        return if (local.startsWith(requiredDir.normalize())) local else null
    }

    fun resolveAppliedTargets(): List<Path> = appliedTargetRaw.orEmpty().split(',').mapNotNull { part ->
        val value = part.trim().ifEmpty { return@mapNotNull null }
        val path = DlcPaths.parsePathLenient(value) ?: return@mapNotNull null
        (if (path.isAbsolute) path else DlcPaths.gameDir().resolve(path)).normalize()
    }

    fun resolveDisplayName(): String = baseName.ifBlank { identifier.ifBlank { "required" } }
}
