package com.cozooo.dlc_manager.client.remote

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcUserPaths
import java.io.IOException
import java.nio.file.Path
import java.util.Locale
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readLines

object DlcRemoteMarker {
    private val logger: Logger = Logger.getLogger(DlcRemoteMarker::class.java.name)
    private const val STORE_FILE = "remote-skip.dc"
    private const val SKIPPED_KEY = "skipped"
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
            return readKeys(storePath).contains(entryKey)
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
            val readable = !storePath.exists() || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null
            val keys = readKeys(storePath)
            if (!keys.add(entryKey) && readable && storePath.exists()) {
                return
            }
            writeKeys(storePath, keys)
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
            val readable = !storePath.exists() || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null
            val keys = readKeys(storePath)
            var changed = false
            val scopePrefix = scopeKeyFor(dlcRoot) + "#"
            val modpack = DlcConfig.getModpack()
            val packPrefix = if (modpack.isNullOrBlank()) null else "pack:" + modpack.trim() + "@"
            val iterator = keys.iterator()
            while (iterator.hasNext()) {
                val existing = iterator.next()
                if (existing.startsWith(scopePrefix) || (packPrefix != null && existing.startsWith(packPrefix))) {
                    iterator.remove()
                    changed = true
                }
            }
            if (!changed && readable) {
                return
            }
            writeKeys(storePath, keys)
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
            val readable = !storePath.exists() || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null
            val keys = readKeys(storePath)
            val entryKey = entryKey(dlcRoot, normalized)
            val changed = entryKey != null && keys.remove(entryKey)
            if (!changed && readable) {
                return
            }
            writeKeys(storePath, keys)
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
        if (legacyParts.isNotEmpty()) {
            val existing = readKeys(storePath)
            var changed = false
            for (part in legacyParts) {
                val key = entryKey(dlcRoot, part)
                if (key != null && existing.add(key)) {
                    changed = true
                }
            }
            if (changed || !storePath.exists()) {
                writeKeys(storePath, existing)
            }
        }
        deleteLegacyMarker(dlcRoot)
    }

    private fun deleteLegacyMarker(dlcRoot: Path) {
        val marker = resolveRemoteRoot(dlcRoot).resolve(SKIP_MARKER)
        try {
            marker.deleteIfExists()
        } catch (_: IOException) {
        }
    }

    private fun normalizeKey(key: String?): String? {
        val normalized = key?.trim()?.lowercase(Locale.ROOT)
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

    private fun readKeys(storePath: Path): LinkedHashSet<String> {
        val keys = LinkedHashSet<String>()
        val objectValue = DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC)
        val skipped = DlcDcConfigIO.getArrayIgnoreCase(objectValue, SKIPPED_KEY) ?: return keys
        for (element in skipped) {
            if (element != null && element.isScalar) {
                val value = element.asString()
                if (value != null && value.isNotBlank()) {
                    keys.add(value)
                }
            }
        }
        return keys
    }

    private fun writeKeys(storePath: Path, keys: Set<String>): Boolean {
        val objectValue = DcObject()
        val skipped = DcArray()
        for (existing in keys) {
            skipped.add(existing)
        }
        objectValue.put(SKIPPED_KEY, skipped)
        return try {
            storePath.parent?.createDirectories()
            if (DlcDcConfigIO.write(storePath, objectValue, DlcDcConfigIO.Layout.GENERIC)) {
                return true
            }
            if (storePath.exists() &&
                DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) == null &&
                DlcDcFormatUtil.writeGenericFresh(storePath, objectValue)
            ) {
                return true
            }
            logger.log(Level.WARNING, "Failed to persist remote skip state to {0}", storePath)
            false
        } catch (e: IOException) {
            logger.log(Level.WARNING, "Failed to persist remote skip state to $storePath: ${e.message}", e)
            false
        }
    }
}
