package com.cozooo.dlc_manager.client.notice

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
import kotlin.io.path.exists

object DlcNoticeStateStore {
    private val logger: Logger = Logger.getLogger(DlcNoticeStateStore::class.java.name)
    private const val STORE_FILE = "notice-state.dc"
    private const val SHOWN_KEY = "shown"
    private val lock = Any()

    @JvmStatic
    fun defaultStorePath(): Path = DlcUserPaths.stateFile(STORE_FILE)

    @JvmStatic
    fun resolveDlcRoot(): Path? = DlcConfig.getDlcRoots().firstOrNull()

    @JvmStatic
    fun isNeverShow(dlcRoot: Path?): Boolean = isNeverShow(dlcRoot, defaultStorePath())

    @JvmStatic
    fun isNeverShow(dlcRoot: Path?, storePath: Path?): Boolean {
        if (dlcRoot == null || storePath == null) return false
        synchronized(lock) {
            val key = keyFor(dlcRoot)
            return key.isNotBlank() && readKeys(storePath).contains(key)
        }
    }

    @JvmStatic
    fun setNeverShow(dlcRoot: Path?, neverShow: Boolean): Boolean =
        setNeverShow(dlcRoot, neverShow, defaultStorePath())

    @JvmStatic
    fun setNeverShow(dlcRoot: Path?, neverShow: Boolean, storePath: Path?): Boolean {
        if (dlcRoot == null || storePath == null) return false
        synchronized(lock) {
            val key = keyFor(dlcRoot)
            if (key.isBlank()) return false
            val readable = !storePath.exists() || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null
            val keys = readKeys(storePath)
            val changed = if (neverShow) keys.add(key) else keys.remove(key)
            if (!changed && readable && (!neverShow || storePath.exists())) return true
            return writeKeys(storePath, keys)
        }
    }

    @JvmStatic
    fun clearNeverShow(dlcRoot: Path?): Boolean = clearNeverShow(dlcRoot, defaultStorePath())

    @JvmStatic
    fun clearNeverShow(dlcRoot: Path?, storePath: Path?): Boolean {
        if (dlcRoot == null || storePath == null) return false
        synchronized(lock) {
            val readable = !storePath.exists() || DlcDcConfigIO.read(storePath, DlcDcConfigIO.Layout.GENERIC) != null
            val keys = readKeys(storePath)
            var changed = false
            val exactKey = keyFor(dlcRoot)
            if (exactKey.isNotBlank() && keys.remove(exactKey)) {
                changed = true
            }
            val modpack = DlcConfig.getModpack()
            if (!modpack.isNullOrBlank()) {
                val prefix = "pack:" + modpack.trim() + "@"
                val iterator = keys.iterator()
                while (iterator.hasNext()) {
                    if (iterator.next().startsWith(prefix)) {
                        iterator.remove()
                        changed = true
                    }
                }
            }
            if (!changed && readable) return true
            return writeKeys(storePath, keys)
        }
    }

    @JvmStatic
    fun keyFor(dlcRoot: Path?): String {
        if (dlcRoot == null) return ""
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

    private fun writeKeys(storePath: Path, keys: Set<String>): Boolean {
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
            logger.log(Level.WARNING, "Failed to persist notice state to {0}", storePath)
            false
        } catch (e: IOException) {
            logger.log(Level.WARNING, "Failed to persist notice state to $storePath: ${e.message}", e)
            false
        }
    }
}
