package com.cozooo.dlc_manager.client.remote

import com.cozooo.dlc_manager.core.ensureParentDirectories
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.io.path.writeLines

object DlcRemoteMarker {
    const val SKIP_MARKER: String = "SKIP"
    const val PART_DLC: String = "dlc"
    const val PART_DLC_PACK: String = "dlcpack"

    @JvmStatic
    fun hasPartMarker(dlcRoot: Path?): Boolean {
        return hasPartMarker(dlcRoot, PART_DLC)
    }

    @JvmStatic
    fun hasPartMarker(dlcRoot: Path?, key: String?): Boolean {
        if (dlcRoot == null) {
            return false
        }
        val marker = resolveRemoteRoot(dlcRoot).resolve(SKIP_MARKER)
        if (!marker.exists()) {
            return false
        }
        val normalized = normalizeKey(key) ?: return false
        return readPartKeys(marker).contains(normalized)
    }

    @JvmStatic
    fun writePartMarker(dlcRoot: Path?) {
        writePartMarker(dlcRoot, PART_DLC)
    }

    @JvmStatic
    fun writePartMarker(dlcRoot: Path?, key: String?) {
        if (dlcRoot == null) {
            return
        }
        val normalized = normalizeKey(key) ?: return
        val remoteRoot = resolveRemoteRoot(dlcRoot)
        try {
            remoteRoot.createDirectories()
            val marker = remoteRoot.resolve(SKIP_MARKER)
            val keys = readPartKeys(marker)
            keys.add(normalized)
            writePartKeys(marker, keys)
        } catch (_: IOException) {
        }
    }

    @JvmStatic
    fun clearPartMarker(dlcRoot: Path?) {
        if (dlcRoot == null) {
            return
        }
        val marker = resolveRemoteRoot(dlcRoot).resolve(SKIP_MARKER)
        try {
            marker.deleteIfExists()
        } catch (_: IOException) {
        }
    }

    @JvmStatic
    fun clearPartMarker(dlcRoot: Path?, key: String?) {
        if (dlcRoot == null) {
            return
        }
        val normalized = normalizeKey(key) ?: return
        val marker = resolveRemoteRoot(dlcRoot).resolve(SKIP_MARKER)
        try {
            val keys = readPartKeys(marker)
            keys.remove(normalized)
            if (keys.isEmpty()) {
                marker.deleteIfExists()
            } else {
                writePartKeys(marker, keys)
            }
        } catch (_: IOException) {
        }
    }

    @JvmStatic
    fun resolveRemoteRoot(dlcRoot: Path): Path {
        return dlcRoot.resolve("remote")
    }

    private fun normalizeKey(key: String?): String? {
        val normalized = key?.trim()?.lowercase()
        if (normalized.isNullOrBlank()) {
            return null
        }
        return normalized
    }

    private fun readPartKeys(marker: Path): MutableSet<String> {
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

    @Throws(IOException::class)
    private fun writePartKeys(marker: Path, keys: Set<String>) {
        marker.ensureParentDirectories()
        marker.writeLines(keys.sorted())
    }
}
