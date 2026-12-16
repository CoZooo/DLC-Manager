package com.cozooo.dlc_manager.client

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcUserPaths
import java.io.IOException
import java.nio.file.Path
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists

object DlcFirstRunStore {
    private val logger: Logger = Logger.getLogger(DlcFirstRunStore::class.java.name)
    private const val STORE_FILE = "first-run.dc"
    private const val LEGACY_MARKER = "ShownOnFirstRun"
    private const val SHOWN_KEY = "shown"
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
            return readKeys(storePath).contains(key)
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
            val readable = !storePath.exists() || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null
            val keys = readKeys(storePath)
            if (!keys.add(key) && readable && storePath.exists()) return true
            val objectValue = DcObject()
            val shown = DcArray()
            for (existing in keys) {
                shown.add(existing)
            }
            objectValue.put(SHOWN_KEY, shown)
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
                logger.log(Level.WARNING, "Failed to persist first-run state to {0}", storePath)
                false
            } catch (e: IOException) {
                logger.log(Level.WARNING, "Failed to persist first-run state to $storePath: ${e.message}", e)
                false
            }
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

    private fun readKeys(storePath: Path): LinkedHashSet<String> {
        val keys = LinkedHashSet<String>()
        val objectValue = DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC)
        val shown = DlcDcConfigIO.getArrayIgnoreCase(objectValue, SHOWN_KEY) ?: return keys
        for (element in shown) {
            if (element != null && element.isScalar) {
                val value = element.asString()
                if (value.isNotBlank()) keys.add(value)
            }
        }
        return keys
    }

    private fun clearLegacyMarker(dlcRoot: Path): Boolean {
        return try {
            dlcRoot.resolve(LEGACY_MARKER).deleteIfExists()
        } catch (_: IOException) {
            false
        }
    }
}
