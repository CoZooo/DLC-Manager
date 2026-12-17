package com.cozooo.dlc_manager.client.remote

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcType
import java.io.IOException
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists

object DlcRemoteRuntime {
    private var promptedThisSession = false

    @JvmStatic
    fun hasMissing(): Boolean {
        return collectMissing(false).isNotEmpty()
    }

    @JvmStatic
    fun hasMissingDlcPacks(): Boolean {
        return collectMissing(true).isNotEmpty()
    }

    @JvmStatic
    fun pollMissingForManagerPrompt(): List<DlcRemoteEntry> {
        if (!DlcConfig.isComplementAutoPromptEnabled()) {
            return emptyList()
        }
        if (promptedThisSession) {
            return emptyList()
        }
        val dlcRoot = DlcConfig.getDlcRoots().firstOrNull()
        if (dlcRoot != null && DlcRemoteMarker.hasPartMarker(dlcRoot, DlcRemoteMarker.PART_DLC)) {
            return emptyList()
        }
        val missing = collectMissing(false)
        if (missing.isNotEmpty()) {
            promptedThisSession = true
        }
        return missing
    }

    @JvmStatic
    fun markPrompted() {
        promptedThisSession = true
    }

    @JvmStatic
    fun resetPromptState() {
        promptedThisSession = false
    }

    @JvmStatic
    fun collectMissing(): List<DlcRemoteEntry> {
        return collectMissing(false)
    }

    @JvmStatic
    fun collectMissingDlcPacks(): List<DlcRemoteEntry> {
        return collectMissing(true)
    }

    private fun collectMissing(dlcPackOnly: Boolean): List<DlcRemoteEntry> {
        val missing = ArrayList<DlcRemoteEntry>()
        val seen = LinkedHashSet<java.nio.file.Path>()
        for (dlcRoot in DlcConfig.getDlcRoots()) {
            val normalized = dlcRoot.toAbsolutePath().normalize()
            if (!seen.add(normalized)) {
                continue
            }
            val entries = DlcRemoteLoader.load(dlcRoot)
            for (entry in entries) {
                val isPack = entry.type == DlcType.DLC_PACK
                if (dlcPackOnly != isPack) {
                    continue
                }
                val target = entry.getTargetPath()
                if (target == null || !target.exists()) {
                    missing.add(entry)
                }
            }
        }
        return missing
    }

    @JvmStatic
    fun updateFileNameKey(entry: DlcRemoteEntry?, fileName: String?) {
        if (entry == null) {
            return
        }
        val normalized = normalizeFileName(fileName) ?: return
        val config = entry.configPath
        if (config == null || !config.exists()) {
            return
        }
        val obj = DlcDcConfigIO.read(config, DlcDcConfigIO.Layout.DLC_STRUCTURED) ?: return
        val reordered = reorderRemoteObject(obj, normalized)
        val target = DlcDcFormatUtil.toDcPath(config)
        if (target != null && DlcDcFormatUtil.write(target, reordered)) {
            if (target != config) {
                try {
                    config.deleteIfExists()
                } catch (_: IOException) {
                }
            }
            entry.configPath = target
        }
        entry.fileNameHint = normalized
    }

    private fun reorderRemoteObject(obj: DcObject, fileNameOverride: String?): DcObject {
        val ordered = DcObject()
        ordered.put("modrinth_projectid", getString(obj, "modrinth_projectid"))
        ordered.put("modrinth_versionid", getString(obj, "modrinth_versionid"))

        val directUrl = obj.get("directUrl")
        if (directUrl == null || directUrl.isNull) {
            ordered.put("directUrl", "")
        } else {
            ordered.put("directUrl", directUrl.deepCopy())
        }

        var priority = DlcDownloadCandidate.readPriority(obj)
        if (priority.isNullOrBlank()) {
            priority = "curseforge"
        }
        ordered.put("priority", priority)

        ordered.put("identifier", getIdentifier(obj))

        var type = getString(obj, "type")
        if (type.isNullOrBlank()) {
            type = "mod"
        }
        ordered.put("type", type)
        val appliedTarget = getString(obj, "target")
        if (!appliedTarget.isNullOrBlank()) {
            ordered.put("target", appliedTarget)
        }

        var fileName = fileNameOverride
        if (fileName.isNullOrBlank()) {
            fileName = getFileName(obj)
        }
        if (!fileName.isNullOrBlank()) {
            ordered.put("source", fileName)
        }

        ordered.put("hidden", getBoolean(obj, "hidden", false))
        ordered.put("AllowEnableByAll", getBoolean(obj, "AllowEnableByAll", true))

        val deps = obj.get("dependencies")
        ordered.put("dependencies", normalizeRelationElement(deps))
        val conflicts = obj.get("conflicts")
        ordered.put("conflicts", normalizeRelationElement(conflicts))

        val display = (obj.get("DisplayName") as? DcObject)?.deepCopy() ?: DcObject()
        if (display.isEmpty) {
            display.put("en_us", "")
        }
        ordered.put("DisplayName", display)
        ordered.put("alarm", getBoolean(obj, "alarm", false))

        val tip = (obj.get("tip") as? DcObject)?.deepCopy() ?: DcObject()
        ordered.put("tip", tip)

        for ((key, value) in obj.entrySet()) {
            if (key == null || ordered.has(key)) {
                continue
            }
            ordered.put(key, value?.deepCopy() ?: DcValue.nullValue())
        }
        return ordered
    }

    private fun getString(obj: DcObject?, key: String?): String {
        if (obj == null || key == null) {
            return ""
        }
        val value = obj.get(key)
        return if (value != null && value.isScalar) value.asString() else ""
    }

    private fun getIdentifier(obj: DcObject): String {
        return getString(obj, "identifier")
    }

    private fun getFileName(obj: DcObject): String {
        return getString(obj, "source")
    }

    private fun normalizeRelationElement(element: DcValue?): DcValue {
        if (element == null || element.isNull) {
            return DcString.of("")
        }
        if (element.isScalar) {
            return element.deepCopy()
        }
        if (element is DcArray) {
            val array = DcArray()
            for (child in element) {
                array.add(normalizeRelationElement(child))
            }
            return array
        }
        if (element is DcObject) {
            val normalized = DcObject()
            for ((key, value) in element.entrySet()) {
                if (key == null || normalized.has(key)) {
                    continue
                }
                normalized.put(key, normalizeRelationElement(value))
            }
            return normalized
        }
        return DcString.of("")
    }

    private fun resolveDisplayNames(entry: DlcRemoteEntry?): Map<String, String> {
        val values = HashMap<String, String>()
        if (entry != null) {
            values.putAll(entry.getDisplayNames())
        }
        if (values.isNotEmpty()) {
            return values
        }
        val obj = if (entry == null) null else DlcDcConfigIO.read(entry.configPath, DlcDcConfigIO.Layout.DLC_STRUCTURED)
        values.putAll(readLocalizedAny(obj, "DisplayName"))
        return values
    }

    private fun resolveTips(entry: DlcRemoteEntry?): Map<String, String> {
        val values = HashMap<String, String>()
        if (entry != null) {
            values.putAll(entry.getTips())
        }
        if (values.isNotEmpty()) {
            return values
        }
        val obj = if (entry == null) null else DlcDcConfigIO.read(entry.configPath, DlcDcConfigIO.Layout.DLC_STRUCTURED)
        values.putAll(readLocalizedAny(obj, "tip"))
        return values
    }

    private fun readLocalizedAny(obj: DcObject?, key: String?): Map<String, String> {
        val values = HashMap<String, String>()
        if (obj == null || key.isNullOrBlank()) {
            return values
        }
        val dcObject = DlcDcConfigIO.getObjectIgnoreCase(obj, key)
        if (dcObject != null) {
            for ((entryKey, value) in dcObject.entrySet()) {
                if (value == null || !value.isScalar) {
                    continue
                }
                val lang = DlcDcConfigIO.normalizeLangKey(entryKey) ?: continue
                values[lang] = value.asString()
            }
        }
        if (values.isNotEmpty()) {
            return values
        }
        val single = DlcDcConfigIO.getStringIgnoreCase(obj, key)
        if (!single.isNullOrBlank()) {
            values["en_us"] = single
        }
        return values
    }

    private fun getBoolean(obj: DcObject?, key: String?, fallback: Boolean): Boolean {
        if (obj == null || key == null) {
            return fallback
        }
        return when (val value = obj.get(key)) {
            is DcBoolean -> value.value()
            is DcString -> value.value().toBoolean()
            else -> fallback
        }
    }

    private fun normalizeFileName(fileName: String?): String? {
        if (fileName == null) {
            return null
        }
        var trimmed = DlcDownloadUtil.stripQuery(fileName) ?: return null
        trimmed = trimmed.trim()
        if (trimmed.isEmpty()) {
            return null
        }
        if (DlcDcFormatUtil.isDcName(trimmed)) {
            return null
        }
        return trimmed.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    }
}
