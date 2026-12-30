package com.cozooo.dlc_manager.client.remote

import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcEntryStore
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcUserPaths
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readLines

object DlcRemoteMarker {
    private const val STORE_FILE = "remote-skip.dc"
    private val skipped = DlcDcEntryStore("skipped")
    private val lock = Any()

    const val SKIP_MARKER: String = "SKIP"
    const val PART_DLC: String = "dlc"
    const val PART_DLC_PACK: String = "dlcpack"

    @JvmStatic
    fun defaultStorePath(): Path = DlcUserPaths.stateFile(STORE_FILE)

    @JvmStatic
    fun hasPartMarker(dlcRoot: Path?): Boolean {
        return hasPartMarker(dlcRoot, PART_DLC)
    }

    @JvmStatic
    fun hasPartMarker(dlcRoot: Path?, key: String?): Boolean {
        return hasPartMarker(dlcRoot, key, defaultStorePath())
    }

    @JvmStatic
    fun hasPartMarker(dlcRoot: Path?, key: String?, storePath: Path?): Boolean {
        if (dlcRoot == null || storePath == null) {
            return false
        }
        val normalized = normalizeKey(key) ?: return false
        synchronized(lock) {
            migrateLegacyMarker(dlcRoot, storePath)
            val entryKey = entryKey(dlcRoot, normalized) ?: return false
            return skipped.contains(storePath, entryKey)
        }
    }

    @JvmStatic
    fun writePartMarker(dlcRoot: Path?) {
        writePartMarker(dlcRoot, PART_DLC)
    }

    @JvmStatic
    fun writePartMarker(dlcRoot: Path?, key: String?) {
        writePartMarker(dlcRoot, key, defaultStorePath())
    }

    @JvmStatic
    fun writePartMarker(dlcRoot: Path?, key: String?, storePath: Path?) {
        if (dlcRoot == null || storePath == null) {
            return
        }
        val normalized = normalizeKey(key) ?: return
        synchronized(lock) {
            migrateLegacyMarker(dlcRoot, storePath)
            val entryKey = entryKey(dlcRoot, normalized) ?: return
            skipped.edit(storePath) { add(entryKey) }
        }
    }

    @JvmStatic
    fun clearPartMarker(dlcRoot: Path?) {
        clearAllPartMarkers(dlcRoot, defaultStorePath())
    }

    @JvmStatic
    fun clearAllPartMarkers(dlcRoot: Path?, storePath: Path?) {
        if (dlcRoot == null || storePath == null) {
            return
        }
        synchronized(lock) {
            deleteLegacyMarker(dlcRoot)
            val scopePrefix = scopeKeyFor(dlcRoot) + "#"
            val modpack = DlcConfig.getModpack()
            val packPrefix = if (modpack.isNullOrBlank()) null else "pack:" + modpack.trim() + "@"
            skipped.edit(storePath) {
                removeAll { it.startsWith(scopePrefix) || (packPrefix != null && it.startsWith(packPrefix)) }
            }
        }
    }

    @JvmStatic
    fun clearPartMarker(dlcRoot: Path?, key: String?) {
        clearPartMarker(dlcRoot, key, defaultStorePath())
    }

    @JvmStatic
    fun clearPartMarker(dlcRoot: Path?, key: String?, storePath: Path?) {
        if (dlcRoot == null || storePath == null) {
            return
        }
        val normalized = normalizeKey(key) ?: return
        synchronized(lock) {
            migrateLegacyMarker(dlcRoot, storePath)
            val entryKey = entryKey(dlcRoot, normalized) ?: return
            skipped.edit(storePath) { remove(entryKey) }
        }
    }

    @JvmStatic
    fun resolveRemoteRoot(dlcRoot: Path): Path {
        return dlcRoot.resolve("remote")
    }

    @JvmStatic
    fun scopeKeyFor(dlcRoot: Path?): String {
        if (dlcRoot == null) {
            return ""
        }
        val modpack = DlcConfig.getModpack()
        if (modpack.isNullOrBlank()) {
            return "path:" + dlcRoot.toAbsolutePath().normalize()
        }
        return "pack:" + modpack.trim() + "@" + installedVersion(dlcRoot)
    }

    private fun entryKey(dlcRoot: Path, normalizedPartKey: String): String? {
        val scope = scopeKeyFor(dlcRoot)
        if (scope.isBlank() || normalizedPartKey.isBlank()) {
            return null
        }
        return "$scope#$normalizedPartKey"
    }

    private fun installedVersion(dlcRoot: Path): String {
        val path = DlcPaths.resolveVersionConfigPath(dlcRoot)
        val objectValue = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC)
        var version = DlcDcConfigIO.getStringIgnoreCase(objectValue, "version")
        if (version.isNullOrBlank()) {
            version = DlcDcConfigIO.getStringIgnoreCase(objectValue, "base")
        }
        return version?.trim().orEmpty()
    }

    private fun migrateLegacyMarker(dlcRoot: Path, storePath: Path) {
        val marker = resolveRemoteRoot(dlcRoot).resolve(SKIP_MARKER)
        if (!marker.exists()) {
            return
        }
        val legacyParts = readLegacyPartKeys(marker)
        val keys = legacyParts.mapNotNull { entryKey(dlcRoot, it) }
        if (keys.isEmpty() || skipped.edit(storePath) { addAll(keys) }) deleteLegacyMarker(dlcRoot)
    }

    private fun deleteLegacyMarker(dlcRoot: Path) {
        val marker = resolveRemoteRoot(dlcRoot).resolve(SKIP_MARKER)
        try {
            marker.deleteIfExists()
        } catch (_: IOException) {
        }
    }

    private fun normalizeKey(key: String?): String? {
        val normalized = key?.trim()?.lowercase()
        if (normalized.isNullOrBlank()) {
            return null
        }
        return normalized
    }

    private fun readLegacyPartKeys(marker: Path): LinkedHashSet<String> {
        if (!marker.exists()) {
            return LinkedHashSet()
        }
        return try {
            val lines = marker.readLines()
            val keys = LinkedHashSet<String>()
            for (line in lines) {
                val normalized = normalizeKey(line)
                if (normalized != null) {
                    keys.add(normalized)
                }
            }
            keys
        } catch (_: IOException) {
            LinkedHashSet()
        }
    }
}
