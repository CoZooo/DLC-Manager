package com.cozooo.dlc_manager.client.sync

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.client.preset.DlcPresetStateStore
import com.cozooo.dlc_manager.client.preset.DlcPresetStatus
import com.cozooo.dlc_manager.core.*
import com.cozooo.dlc_manager.core.DlcDcFormatUtil.Record
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import com.cozooo.dlc_manager.sync.DlcSyncFailure
import com.cozooo.dlc_manager.sync.DlcSyncModel.*
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.fileSize
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.name
import kotlin.io.path.useDirectoryEntries
import kotlin.io.path.walk

class DlcSyncContent(private val roots: List<Path>) {
    private val manager = DlcPaths.managerConfigDir()
    fun managerPath(key: String): Path {
        if (key != "manager:config.dc" && key != "manager:version.dc") throw DlcSyncFailure("not_settings")
        val path = manager.resolve(key.removePrefix("manager:"))
        var part: Path? = path
        while (part != null && part.startsWith(manager)) {
            if (part.isSymbolicLink()) throw DlcSyncFailure("symbolic_settings")
            part = part.parent
        }
        return path
    }

    @OptIn(ExperimentalPathApi::class)
    fun manifest(): List<Item> = buildList {
        add(item("manager:config.dc", managerPath("manager:config.dc")))
        val version = DlcPaths.resolveVersionConfigPath(roots.firstOrNull())
        if (version.isRegularFile()) versionItem(version)?.let(::add)
        val statuses by lazy(LazyThreadSafetyMode.NONE) { DlcPresetStateStore.loadPresetStatus() }
        for ((index, root) in roots.withIndex()) {
            val presets = root.resolve("preset")
            if (presets.isDirectory()) {
                val files = presets.walk().filter { DlcDcConfigIO.isDc(it) && it.isRegularFile() }.sorted()
                for (path in files) {
                    val key = "$index:" + root.relativize(path).invariantSeparatorsPathString
                    add(presetItem(key, path, statuses))
                }
            }
            val updates = root.resolve("update")
            if (updates.isDirectory()) updates.useDirectoryEntries { paths ->
                val files = paths.filter { it.name.endsWith(".zip", true) && it.isRegularFile() }.sorted()
                for (path in files) {
                    val pkg = DlcUpdatePackage.fromZip(path) ?: continue
                    try {
                        add(updateItem("$index:update/" + path.name, path, pkg))
                    } catch (_: IOException) {
                    }
                }
            }
        }
    }

    private fun file(key: String, path: Path): File {
        val anchor = if (path.startsWith(manager)) manager else roots.firstOrNull { path.startsWith(it) } ?: throw DlcSyncFailure("outside_roots")
        var part: Path? = path
        while (part != null && part.startsWith(anchor)) {
            if (part.isSymbolicLink()) throw DlcSyncFailure("symbolic_file")
            part = part.parent
        }
        return File(key, path.fileSize(), DlcFileMatch.hash(path))
    }

    fun item(key: String, path: Path): Item = when {
        key == "manager:version.dc" -> versionItem(path) ?: throw DlcSyncFailure("version_missing", key)
        key.startsWith("manager:") -> DlcSyncSettings.item(key, path)
        !path.isRegularFile() -> throw DlcSyncFailure("file_missing", key)
        key.substringAfter(':').startsWith("preset/") -> presetItem(key, path, DlcPresetStateStore.loadPresetStatus())
        else -> updateItem(key, path, DlcUpdatePackage.fromZip(path) ?: throw DlcSyncFailure("invalid_update", key))
    }

    private fun versionItem(path: Path): Item? {
        val value = DlcDcFormatUtil.readRecord(path) ?: return null
        val base = value.text("version")?.takeIf(String::isNotBlank) ?: value.text("base")?.takeIf(String::isNotBlank) ?: return null
        val dlc = value.text("dlc").orEmpty()
        val platform = if (DlcPlatformServices.isDedicatedServer()) "server" else "client"
        val key = "manager:version.dc"
        return Item(key, "version", file(key, path), emptyList(), null, emptyMap(), emptyMap(), Update(base, dlc, base, dlc, platform))
    }

    private fun presetItem(key: String, path: Path, statuses: Map<String, DlcPresetStatus>): Item {
        val record = Record(DcDocuments.read(path).root())
        val id = record.category("basic")?.text("identifier")?.trim()?.takeIf(String::isNotEmpty)
            ?: record.text("identifier")?.trim()?.takeIf(String::isNotEmpty)
            ?: DlcDcFormatUtil.stripConfigExtension(path.name)
        return Item(
            key, id, file(key, path), emptyList(), statuses[id]?.isEnabled == true,
            record.localized("DisplayName"), record.localized("tip"),
        )
    }

    private fun updateItem(key: String, path: Path, pkg: DlcUpdatePackage): Item {
        val manifest = pkg.manifest
        val version = manifest.version ?: throw DlcSyncFailure("invalid_update", "$key")
        val base = version.base
        val old = version.dlcOld
        if (base.isNullOrBlank()) throw DlcSyncFailure("update_versions_missing", "$key")
        val normalizedOld = old?.takeIf { it.isNotBlank() } ?: ""
        val updated = version.dlcNew?.takeIf { it.isNotBlank() } ?: normalizedOld
        val next = version.baseNew?.takeIf { it.isNotBlank() } ?: base
        return Item(key, pkg.name, file(key, path), emptyList(), null, emptyMap(), manifest.changelog, Update(base, normalizedOld, next, updated, version.platform))
    }
}
