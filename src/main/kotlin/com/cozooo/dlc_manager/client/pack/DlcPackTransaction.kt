package com.cozooo.dlc_manager.client.pack

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import java.nio.file.Path
import kotlin.io.path.exists

class DlcPackTransaction @JvmOverloads constructor(
    @JvmField var status: Status,
    @JvmField var identifier: String,
    @JvmField var stagingId: String,
    movedPaths: Collection<String>?,
    writtenPaths: Collection<String>?,
    enabledDlc: Collection<String>? = emptyList(),
    disabledDlc: Collection<String>? = emptyList(),
    enabledPresets: Collection<String>? = emptyList(),
    disabledPresets: Collection<String>? = emptyList(),
    @JvmField var replacement: Boolean = false,
) {
    enum class Status {
        RUNNING,
        CANCELLED,
        COMMITTED,
        ROLLED_BACK,
    }

    @JvmField val movedPaths: MutableList<String> = ArrayList()
    @JvmField val writtenPaths: MutableList<String> = ArrayList()
    @JvmField val enabledDlc: MutableList<String> = ArrayList()
    @JvmField val disabledDlc: MutableList<String> = ArrayList()
    @JvmField val enabledPresets: MutableList<String> = ArrayList()
    @JvmField val disabledPresets: MutableList<String> = ArrayList()

    init {
        addAll(this.movedPaths, movedPaths)
        addAll(this.writtenPaths, writtenPaths)
        addAllTokens(this.enabledDlc, enabledDlc)
        addAllTokens(this.disabledDlc, disabledDlc)
        addAllTokens(this.enabledPresets, enabledPresets)
        addAllTokens(this.disabledPresets, disabledPresets)
    }

    fun addMovedPath(path: String?) {
        addPath(movedPaths, path)
    }

    fun addWrittenPath(path: String?) {
        addPath(writtenPaths, path)
    }

    fun addEnabledDlc(id: String?) {
        addToken(enabledDlc, id)
    }

    fun addDisabledDlc(id: String?) {
        addToken(disabledDlc, id)
    }

    fun addEnabledPreset(id: String?) {
        addToken(enabledPresets, id)
    }

    fun addDisabledPreset(id: String?) {
        addToken(disabledPresets, id)
    }

    fun save(path: Path?): Boolean {
        if (path == null) {
            return false
        }
        val obj = DcObject()
        obj.put("status", status.name.lowercase())
        obj.put("identifier", identifier)
        obj.put("staging", stagingId)
        obj.put("moved", toArray(movedPaths))
        obj.put("written", toArray(writtenPaths))
        obj.put("enabled_dlc", toArray(enabledDlc))
        obj.put("disabled_dlc", toArray(disabledDlc))
        obj.put("enabled_presets", toArray(enabledPresets))
        obj.put("disabled_presets", toArray(disabledPresets))
        obj.put("replacement", replacement)
        return DlcPackDcFiles.writeAtomic(path, obj)
    }

    companion object {
        @JvmStatic
        fun running(identifier: String, stagingId: String): DlcPackTransaction {
            return DlcPackTransaction(Status.RUNNING, identifier, stagingId, emptyList(), emptyList())
        }

        @JvmStatic
        fun load(path: Path?): DlcPackTransaction? {
            if (path == null || !path.exists()) {
                return null
            }
            val obj = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC) ?: return null
            val status = parseStatus(DlcDcConfigIO.getStringIgnoreCase(obj, "status"))
            val identifier = DlcDcConfigIO.getStringIgnoreCase(obj, "identifier")?.trim()
            val staging = DlcDcConfigIO.getStringIgnoreCase(obj, "staging")?.trim().orEmpty()
            if (status == null || !DlcPackMetadata.isValidIdentifier(identifier)) {
                return null
            }
            return DlcPackTransaction(
                status,
                identifier!!,
                staging,
                readArray(DlcDcConfigIO.getArrayIgnoreCase(obj, "moved")),
                readArray(DlcDcConfigIO.getArrayIgnoreCase(obj, "written")),
                readTokenArray(DlcDcConfigIO.getArrayIgnoreCase(obj, "enabled_dlc")),
                readTokenArray(DlcDcConfigIO.getArrayIgnoreCase(obj, "disabled_dlc")),
                readTokenArray(DlcDcConfigIO.getArrayIgnoreCase(obj, "enabled_presets")),
                readTokenArray(DlcDcConfigIO.getArrayIgnoreCase(obj, "disabled_presets")),
                getBoolean(obj, "replacement"),
            )
        }

        @JvmStatic
        fun parseStatus(value: String?): Status? {
            if (value.isNullOrBlank()) {
                return null
            }
            return Status.values().firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
        }

        private fun addAll(target: MutableList<String>, paths: Collection<String>?) {
            paths?.forEach { addPath(target, it) }
        }

        private fun addAllTokens(target: MutableList<String>, tokens: Collection<String>?) {
            tokens?.forEach { addToken(target, it) }
        }

        private fun addPath(target: MutableList<String>, path: String?) {
            val normalized = DlcPackMeta.normalizeRelativePath(path) ?: return
            if (!target.contains(normalized)) {
                target.add(normalized)
            }
        }

        private fun addToken(target: MutableList<String>, token: String?) {
            val value = token?.trim()
            if (!value.isNullOrBlank() && !target.contains(value)) {
                target.add(value)
            }
        }

        private fun toArray(paths: List<String>): DcArray {
            val array = DcArray()
            for (path in paths) {
                array.add(path)
            }
            return array
        }

        private fun readArray(array: DcArray?): List<String> {
            if (array == null) {
                return emptyList()
            }
            val out = ArrayList<String>()
            array.forEach { element ->
                if (element != null && element.isScalar) {
                    DlcPackMeta.normalizeRelativePath(element.asString())?.let { out.add(it) }
                }
            }
            return out
        }

        private fun readTokenArray(array: DcArray?): List<String> {
            if (array == null) {
                return emptyList()
            }
            val out = ArrayList<String>()
            array.forEach { element ->
                if (element != null && element.isScalar) {
                    val value = try {
                        element.asString().trim()
                    } catch (_: Exception) {
                        null
                    }
                    if (!value.isNullOrBlank() && !out.contains(value)) {
                        out.add(value)
                    }
                }
            }
            return out
        }

        private fun getBoolean(obj: DcObject, key: String): Boolean {
            return when (val value = DlcDcConfigIO.getIgnoreCase(obj, key)) {
                is DcBoolean -> value.value()
                is DcString -> value.value().toBoolean()
                else -> false
            }
        }
    }
}
