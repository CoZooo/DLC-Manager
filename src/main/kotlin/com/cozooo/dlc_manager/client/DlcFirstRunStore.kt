package com.cozooo.dlc_manager.client

import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcEntryStore
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcUserPaths
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.deleteIfExists

object DlcFirstRunStore {
    private const val STORE_FILE = "first-run.dc"
    private const val LEGACY_MARKER = "ShownOnFirstRun"
    private val shown = DlcDcEntryStore("shown")
    private val lock = Any()

    @JvmStatic
    fun defaultStorePath(): Path = DlcUserPaths.stateFile(STORE_FILE)

    @JvmStatic
    fun wasShown(dlcRoot: Path?): Boolean = wasShown(dlcRoot, defaultStorePath())

    @JvmStatic
    fun wasShown(dlcRoot: Path?, storePath: Path?): Boolean {
        if (dlcRoot == null || storePath == null) return false
        synchronized(lock) {
            val key = keyFor(dlcRoot)
            if (clearLegacyMarker(dlcRoot)) {
                markShown(dlcRoot, storePath)
                return true
            }
            return shown.contains(storePath, key)
        }
    }

    @JvmStatic
    fun markShown(dlcRoot: Path?): Boolean = markShown(dlcRoot, defaultStorePath())

    @JvmStatic
    fun markShown(dlcRoot: Path?, storePath: Path?): Boolean {
        if (dlcRoot == null || storePath == null) return false
        synchronized(lock) {
            clearLegacyMarker(dlcRoot)
            val key = keyFor(dlcRoot)
            return shown.edit(storePath) { add(key) }
        }
    }

    @JvmStatic
    fun keyFor(dlcRoot: Path): String {
        val modpack = DlcConfig.getModpack()
        if (modpack.isNullOrBlank()) {
            return "path:" + dlcRoot.toAbsolutePath().normalize()
        }
        return "pack:" + modpack.trim() + "@" + installedVersion(dlcRoot)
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

    private fun clearLegacyMarker(dlcRoot: Path): Boolean {
        return try {
            dlcRoot.resolve(LEGACY_MARKER).deleteIfExists()
        } catch (_: IOException) {
            false
        }
    }
}
