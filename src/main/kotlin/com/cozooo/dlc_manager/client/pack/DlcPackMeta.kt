package com.cozooo.dlc_manager.client.pack

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcPathUtil
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.exists

class DlcPackMeta(
    @JvmField var identifier: String,
    @JvmField var version: String,
    @JvmField var format: String,
    @JvmField var timestamp: String,
    installedPaths: Collection<String>?,
) {
    @JvmField val installedPaths: MutableList<String> = ArrayList()

    init {
        addInstalledPaths(installedPaths)
    }

    fun addInstalledPath(path: String?) {
        val normalized = normalizeRelativePath(path) ?: return
        if (!installedPaths.contains(normalized)) {
            installedPaths.add(normalized)
        }
    }

    fun addInstalledPaths(paths: Collection<String>?) {
        paths?.forEach { addInstalledPath(it) }
    }

    fun save(path: Path?): Boolean {
        if (path == null) {
            return false
        }
        return DlcPackDcFiles.writeAtomic(path, toDcObject())
    }

    @Throws(IOException::class)
    fun saveOrThrow(path: Path?) {
        DlcPackDcFiles.writeAtomicOrThrow(path, toDcObject())
    }

    private fun toDcObject(): DcObject {
        val obj = DcObject()
        val basic = DcObject()
        basic.put("identifier", identifier)
        basic.put("version", version)
        basic.put("format", format)
        basic.put("timestamp", timestamp)
        obj.put("basic", basic)
        val files = DcArray()
        for (installed in installedPaths) {
            files.add(installed)
        }
        obj.put("installed", files)
        return obj
    }

    companion object {
        @JvmStatic
        fun load(path: Path?): DlcPackMeta? {
            if (path == null || !path.exists()) {
                return null
            }
            val obj = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC) ?: return null
            val basic = DlcDcConfigIO.getObjectIgnoreCase(obj, "basic")
            val identifier = DlcDcConfigIO.getStringIgnoreCase(basic, "identifier")?.trim()
            val version = DlcDcConfigIO.getStringIgnoreCase(basic, "version")?.trim()
            if (!DlcPackMetadata.isValidIdentifier(identifier) || !DlcPackMetadata.isValidVersion(version)) {
                return null
            }
            val format = DlcDcConfigIO.getStringIgnoreCase(basic, "format")?.trim().orEmpty()
            val timestamp = DlcDcConfigIO.getStringIgnoreCase(basic, "timestamp")?.trim().orEmpty()
            val installed = ArrayList<String>()
            val array = DlcDcConfigIO.getArrayIgnoreCase(obj, "installed")
            array?.forEach { element ->
                if (element != null && element.isScalar) {
                    normalizeRelativePath(element.asString())?.let { installed.add(it) }
                }
            }
            return DlcPackMeta(identifier!!, version!!, format, timestamp, installed)
        }

        @JvmStatic
        fun normalizeRelativePath(path: String?): String? {
            return DlcPathUtil.normalizeRelativePath(path)
        }
    }
}
