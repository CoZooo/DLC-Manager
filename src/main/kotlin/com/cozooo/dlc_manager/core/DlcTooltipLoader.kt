package com.cozooo.dlc_manager.core

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import java.io.IOException
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.useDirectoryEntries

class DlcTooltipLoader {
    fun loadTooltips(dlcRoot: Path): Map<String, TooltipData> {
        val result = HashMap<String, TooltipData>()
        val infoDir = dlcRoot.resolve("info")
        if (!infoDir.isDirectory()) {
            return result
        }
        try {
            infoDir.useDirectoryEntries { stream ->
                stream
                    .filter { path -> path.fileName != null && DlcDcFormatUtil.isDcName(path.name) }
                    .filter { path -> !isInfoMetaFile(path) }
                    .forEach { path ->
                        val entry = readEntry(path)
                        if (entry != null && entry.dlcName != null) {
                            val data = TooltipData(
                                entry.dlcIdentifier,
                                entry.tip ?: emptyMap(),
                                entry.displayName,
                                entry.type,
                                entry.typeValid,
                                entry.hasTypeField,
                                entry.configType,
                                entry.hidden,
                                entry.allowEnableByAll,
                                entry.dependencies,
                                entry.conflicts,
                                entry.appliedTargetRaw,
                                entry.redirectUrl,
                                entry.fileNames,
                                entry.source,
                                entry.alarm,
                                entry.alarmTips,
                                entry.includes,
                                entry.remoteEntries,
                                DlcFileMatch.mode(entry.matchMode),
                            )
                            result[entry.dlcName!!] = data
                        }
                    }
            }
        } catch (_: IOException) {
        }
        return result
    }

    private fun isInfoMetaFile(path: Path?): Boolean {
        if (path?.fileName == null) {
            return false
        }
        val base = DlcDcFormatUtil.stripConfigExtension(path.fileName.toString())
        return "version".equals(base, ignoreCase = true)
    }

    fun ensureTooltipFile(infoDir: Path, dlcName: String?, type: DlcType?, updateExistingType: Boolean) {
        if (dlcName.isNullOrBlank()) {
            return
        }
        try {
            infoDir.createDirectories()
        } catch (_: IOException) {
            return
        }
        var path = DlcDcFormatUtil.resolveConfigPath(infoDir, dlcName)
        if (path != null && path.exists()) {
            updateTooltipFile(path, dlcName, type, updateExistingType)
            return
        }
        val existingByDlcName = findExistingTooltipByDlcName(infoDir, dlcName)
        if (existingByDlcName != null) {
            updateTooltipFile(existingByDlcName, dlcName, type, updateExistingType)
            return
        }
        path = DlcDcFormatUtil.resolveConfigPath(infoDir, dlcName)
        val obj = buildOrderedTooltipObject(
            null,
            dlcName,
            dlcName,
            buildDefaultDisplayName(dlcName),
            toTypeString(type),
            null,
            null,
            false,
            true,
            DcString.of(""),
            DcString.of(""),
            false,
            DcObject(),
        )
        writeTooltipObject(path, obj)
    }

    private fun findExistingTooltipByDlcName(infoDir: Path?, dlcName: String?): Path? {
        if (infoDir == null || dlcName.isNullOrBlank() || !infoDir.isDirectory()) {
            return null
        }
        return try {
            infoDir.useDirectoryEntries { stream ->
                stream
                    .filter { path -> path.fileName != null && DlcDcFormatUtil.isDcName(path.name) }
                    .firstOrNull { path ->
                        val entry = readEntry(path)
                        entry != null && dlcName == entry.dlcName
                    }
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun updateTooltipFile(path: Path, dlcName: String, type: DlcType?, updateExistingType: Boolean) {
        var obj = readTooltipObject(path) ?: return
        var displayName = localizedObjectFromAny(obj, "DisplayName")
        if (displayName.isEmpty) {
            displayName = buildDefaultDisplayName(dlcName)
        }
        var identifier = getIdentifier(obj)
        if (identifier.isNullOrBlank()) {
            identifier = dlcName
        }

        var typeValue = if (updateExistingType) toTypeString(type) else getString(obj, "type")
        if (typeValue == null) {
            typeValue = toTypeString(type)
        }
        val hidden = getBoolean(obj, "hidden", false)
        val allowEnableByAll = getBoolean(obj, "AllowEnableByAll", true)
        val dependencies = normalizeRelationElement(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"))
        val conflicts = normalizeRelationElement(DlcDcConfigIO.getIgnoreCase(obj, "conflicts"))
        val alarm = getBoolean(obj, "alarm", false)
        val tip = localizedObjectFromAny(obj, "tip")
        val appliedTarget = getString(obj, "target")
        val redirectUrl = getString(obj, "RedirectUrl")
        obj = buildOrderedTooltipObject(
            obj,
            dlcName,
            identifier,
            displayName,
            typeValue,
            appliedTarget,
            redirectUrl,
            hidden,
            allowEnableByAll,
            dependencies,
            conflicts,
            alarm,
            tip,
        )
        writeTooltipObject(path, obj)
    }

    private fun readEntry(path: Path?): TooltipEntry? {
        val obj = readTooltipObject(path) ?: return null
        if (!isTooltipConfigObject(obj)) {
            return null
        }
        val entry = TooltipEntry()
        entry.dlcName = getFileName(obj)
        if (entry.dlcName.isNullOrBlank() && path?.fileName != null) {
            entry.dlcName = DlcDcFormatUtil.stripConfigExtension(path.fileName.toString())
        }
        if (entry.dlcName.isNullOrBlank()) {
            return null
        }
        entry.dlcIdentifier = getIdentifier(obj)
        if (entry.dlcIdentifier.isNullOrBlank()) {
            entry.dlcIdentifier = entry.dlcName
        }
        entry.hasTypeField = DlcDcConfigIO.hasIgnoreCase(obj, "type")
        entry.hidden = getBoolean(obj, "hidden", false)
        entry.allowEnableByAll = getBoolean(obj, "AllowEnableByAll", true)
        entry.dependencies = parseDependencyNames(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"))
        entry.conflicts = parseDependencyNames(DlcDcConfigIO.getIgnoreCase(obj, "conflicts"))
        entry.alarm = getBoolean(obj, "alarm", false)
        entry.matchMode = DlcFileMatch.mode(getString(obj, "mode"))
        entry.fileNames = parseFileNames(DlcDcConfigIO.getIgnoreCase(obj, "fileNames"))
        if (entry.fileNames.isEmpty()) {
            entry.fileNames = parseFileNames(DlcDcConfigIO.getIgnoreCase(obj, "fileName"))
        }
        if (entry.fileNames.isEmpty()) {
            entry.fileNames = parseFileNames(DlcDcConfigIO.getIgnoreCase(obj, "files"))
        }
        entry.source = getString(obj, "source")
        entry.includes = parseStringList(DlcDcConfigIO.getIgnoreCase(obj, "include"))
        entry.remoteEntries = parseRemoteEntries(DlcDcConfigIO.getObjectIgnoreCase(obj, "remote"))
        entry.displayName = readLocalized(localizedObjectFromAny(obj, "DisplayName"))
        if (entry.displayName.isEmpty() && entry.dlcName != null) {
            entry.displayName = readLocalized(buildDefaultDisplayName(entry.dlcName))
        }
        entry.appliedTargetRaw = getString(obj, "target")
        entry.redirectUrl = getString(obj, "RedirectUrl")
        val type = getString(obj, "type")
        if (type != null) {
            val parsed = parseTypeString(type)
            if (parsed != null) {
                entry.type = parsed
                entry.typeValid = true
                entry.configType = "config".equals(type.trim(), ignoreCase = true)
            }
        }
        val tipObj = localizedObjectFromAny(obj, "tip")
        if (!tipObj.isEmpty) {
            val tips = HashMap<String, String>()
            for ((key, value) in tipObj.entrySet()) {
                if (value.isScalar) {
                    val normalizedKey = DlcDcConfigIO.normalizeLangKey(key)
                    if (normalizedKey != null) {
                        tips[normalizedKey] = value.asString()
                    }
                }
            }
            entry.tip = tips
        }
        entry.alarmTips = if (entry.alarm) readLocalized(localizedObjectFromAny(obj, "Alarm")) else emptyMap()
        return entry
    }

    private fun isTooltipConfigObject(obj: DcObject?): Boolean {
        if (obj == null) {
            return false
        }
        return DlcDcConfigIO.hasIgnoreCase(obj, "source") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "identifier") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "DisplayName") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "tip") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "type") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "target") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "RedirectUrl") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "dependencies") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "conflicts") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "source") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "hidden") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "AllowEnableByAll") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "alarm") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "Alarm")
    }

    private fun readTooltipObject(path: Path?): DcObject? {
        if (path?.fileName == null) {
            return null
        }
        return DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.DLC_STRUCTURED)
    }

    private fun writeTooltipObject(path: Path?, obj: DcObject?) {
        if (path == null) {
            return
        }
        DlcDcConfigIO.write(path, obj, DlcDcConfigIO.Layout.DLC_STRUCTURED)
    }

    private fun getString(obj: DcObject?, key: String): String? {
        return DlcDcConfigIO.getStringIgnoreCase(obj, key)
    }

    private fun getIdentifier(obj: DcObject?): String? {
        return getString(obj, "identifier")
    }

    private fun getFileName(obj: DcObject?): String? {
        return getString(obj, "source")
    }

    private fun getBoolean(obj: DcObject?, key: String, fallback: Boolean): Boolean {
        return DlcDcConfigIO.getBooleanIgnoreCase(obj, key, fallback)
    }

    private fun isValidDependencyElement(element: DcValue?): Boolean {
        if (element == null || element.isNull) {
            return false
        }
        return element.isScalar || element.isArray || element.isObject
    }

    private fun needsKeyMigration(obj: DcObject?): Boolean {
        if (obj == null) {
            return false
        }
        return !DlcDcConfigIO.hasIgnoreCase(obj, "source") || !DlcDcConfigIO.hasIgnoreCase(obj, "identifier")
    }

    private fun hasLegacyDownloadKeys(obj: DcObject?): Boolean {
        if (obj == null) {
            return false
        }
        return DlcDcConfigIO.hasIgnoreCase(obj, "modrinth_projectid") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "modrinth_versionid") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "curseforge_projectid") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "curseforge_fileid") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "directUrl") ||
            DlcDcConfigIO.hasIgnoreCase(obj, "priority")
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
        val obj = element.asObject()
        if (isIdentifierOnlyRelationObject(obj)) {
            val normalized = DcObject()
            val identifier = resolveRelationIdentifier(obj)
            normalized.put("identifier", identifier ?: "")
            return normalized
        }
        val normalized = DcObject()
        for ((key, value) in obj.entrySet()) {
            var targetKey = key ?: continue
            if (isIdentifierAlias(key)) {
                targetKey = "identifier"
            }
            if (normalized.has(targetKey)) {
                continue
            }
            normalized.put(targetKey, normalizeRelationElement(value))
        }
        return normalized
    }

    private fun isIdentifierOnlyRelationObject(obj: DcObject?): Boolean {
        if (obj == null || obj.isEmpty) {
            return false
        }
        var hasIdField = false
        for ((key) in obj.entrySet()) {
            if (key == null) {
                continue
            }
            if (isIdentifierAlias(key)) {
                hasIdField = true
                continue
            }
            return false
        }
        return hasIdField
    }

    private fun resolveRelationIdentifier(obj: DcObject?): String? {
        return getString(obj, "identifier")
    }

    private fun isIdentifierAlias(key: String): Boolean {
        return "identifier".equals(key, ignoreCase = true)
    }

    private fun buildOrderedTooltipObject(
        source: DcObject?,
        dlcName: String?,
        dlcIdentifier: String?,
        displayName: DcObject?,
        type: String?,
        appliedTarget: String?,
        redirectUrl: String?,
        hidden: Boolean,
        allowEnableByAll: Boolean,
        dependencies: DcValue?,
        conflicts: DcValue?,
        alarm: Boolean,
        tip: DcObject?,
    ): DcObject {
        val ordered = DcObject()
        val sourceValue = getString(source, "source") ?: dlcName
        ordered.put("source", sourceValue)
        ordered.put("identifier", dlcIdentifier ?: dlcName)
        var normalizedDisplay = displayName
        if (normalizedDisplay == null || normalizedDisplay.isEmpty) {
            normalizedDisplay = buildDefaultDisplayName(dlcName)
        }
        ordered.put("DisplayName", normalizedDisplay)
        ordered.put("type", type)
        if (!appliedTarget.isNullOrBlank()) {
            ordered.put("target", appliedTarget)
        }
        if (!redirectUrl.isNullOrBlank()) {
            ordered.put("RedirectUrl", redirectUrl)
        }
        ordered.put("hidden", hidden)
        ordered.put("AllowEnableByAll", allowEnableByAll)
        ordered.put("dependencies", dependencies ?: DcString.of(""))
        ordered.put("conflicts", conflicts ?: DcString.of(""))
        ordered.put("alarm", alarm)
        ordered.put("tip", tip ?: DcObject())
        if (source != null) {
            for ((key, value) in source.entrySet()) {
                if (key == null || ordered.has(key)) {
                    continue
                }
                if ("modrinth_projectid".equals(key, ignoreCase = true) ||
                    "modrinth_versionid".equals(key, ignoreCase = true) ||
                    "curseforge_projectid".equals(key, ignoreCase = true) ||
                    "curseforge_fileid".equals(key, ignoreCase = true) ||
                    "directUrl".equals(key, ignoreCase = true) ||
                    "priority".equals(key, ignoreCase = true)
                ) {
                    continue
                }
                ordered.put(key, value)
            }
        }
        return ordered
    }

    private fun buildDefaultDisplayName(dlcName: String?): DcObject {
        val obj = DcObject()
        if (dlcName != null) {
            obj.put("en_us", dlcName)
        }
        return obj
    }

    private fun readLocalized(obj: DcObject?): Map<String, String> {
        val values = HashMap<String, String>()
        if (obj == null) {
            return values
        }
        for ((key, value) in obj.entrySet()) {
            if (value.isScalar) {
                val normalizedKey = DlcDcConfigIO.normalizeLangKey(key)
                if (normalizedKey != null) {
                    values[normalizedKey] = value.asString()
                }
            }
        }
        return values
    }

    private fun sanitizeLocalized(obj: DcObject?): DcObject {
        val result = DcObject()
        if (obj == null) {
            return result
        }
        for ((key, value) in obj.entrySet()) {
            if (value.isScalar) {
                val normalizedKey = DlcDcConfigIO.normalizeLangKey(key)
                if (normalizedKey != null) {
                    result.put(normalizedKey, value.asString())
                }
            }
        }
        return result
    }

    private fun localizedObjectFromAny(obj: DcObject?, key: String): DcObject {
        val localized = sanitizeLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, key))
        if (!localized.isEmpty) {
            return localized
        }
        val single = DlcDcConfigIO.getStringIgnoreCase(obj, key)
        if (!single.isNullOrBlank()) {
            localized.put("en_us", single)
        }
        return localized
    }

    private fun parseDependencyNames(element: DcValue?): List<String> {
        val result = LinkedHashSet<String>()
        collectDependencyNames(element, result)
        return ArrayList(result)
    }

    private fun parseFileNames(element: DcValue?): List<String> {
        val result = LinkedHashSet<String>()
        collectFileNames(element, result)
        return ArrayList(result)
    }

    private fun collectFileNames(element: DcValue?, result: MutableSet<String>) {
        if (element == null || element.isNull) {
            return
        }
        if (element.isScalar) {
            val raw = element.asString()
            for (part in raw.split("[\\n\\r,]+".toRegex())) {
                val trimmed = part.trim()
                if (trimmed.isNotEmpty()) {
                    result.add(trimmed.replace('\\', '/'))
                }
            }
            return
        }
        if (element is DcArray) {
            for (child in element) {
                collectFileNames(child, result)
            }
            return
        }
        if (element is DcObject) {
            for ((_, value) in element.entrySet()) {
                collectFileNames(value, result)
            }
        }
    }

    private fun collectDependencyNames(element: DcValue?, result: MutableSet<String>) {
        if (element == null || element.isNull) {
            return
        }
        if (element.isScalar) {
            val raw = element.asString()
            for (part in raw.split("[\\n\\r,]+".toRegex())) {
                val trimmed = part.trim()
                if (trimmed.isNotEmpty()) {
                    result.add(trimmed)
                }
            }
            return
        }
        if (element is DcArray) {
            for (child in element) {
                collectDependencyNames(child, result)
            }
            return
        }
        if (element is DcObject) {
            val name = getString(element, "identifier")
            if (!name.isNullOrBlank()) {
                result.add(name.trim())
                collectDependencyNames(DlcDcConfigIO.getIgnoreCase(element, "dependencies"), result)
                return
            }
            for ((key, value) in element.entrySet()) {
                val before = result.size
                collectDependencyNames(value, result)
                if (result.size == before && value != null && value.isObject && !key.isNullOrBlank()) {
                    result.add(key.trim())
                }
            }
        }
    }

    private class TooltipEntry {
        var dlcName: String? = null
        var dlcIdentifier: String? = null
        var displayName: Map<String, String> = emptyMap()
        var tip: Map<String, String>? = null
        var dependencies: List<String> = emptyList()
        var conflicts: List<String> = emptyList()
        var type: DlcType? = null
        var typeValid = false
        var hasTypeField = false
        var configType = false
        var hidden = false
        var allowEnableByAll = true
        var appliedTargetRaw: String? = null
        var redirectUrl: String? = null
        var fileNames: List<String> = emptyList()
        var source: String? = null
        var alarm = false
        var alarmTips: Map<String, String> = emptyMap()
        var matchMode: String = "hash"
        var includes: List<String> = emptyList()
        var remoteEntries: List<DcObject> = emptyList()
    }

    data class TooltipData(
        val identifier: String?,
        val tips: Map<String, String> = emptyMap(),
        val displayName: Map<String, String> = emptyMap(),
        val type: DlcType?,
        val typeValid: Boolean,
        val hasTypeField: Boolean,
        val configType: Boolean,
        val hidden: Boolean,
        val allowEnableByAll: Boolean,
        val dependencies: List<String> = emptyList(),
        val conflicts: List<String> = emptyList(),
        val appliedTargetRaw: String?,
        val redirectUrl: String?,
        val fileNames: List<String> = emptyList(),
        val source: String?,
        val alarm: Boolean,
        val alarmTips: Map<String, String> = emptyMap(),
        val includes: List<String> = emptyList(),
        val remoteEntries: List<DcObject> = emptyList(),
        val matchMode: String = "hash",
    )

    companion object {
        private val TYPE_MAP: Map<String, DlcType> = mapOf(
            "mod" to DlcType.MOD,
            "resourcepack" to DlcType.RESOURCE_PACK,
            "datapack" to DlcType.DATA_PACK,
            "gunpack" to DlcType.TACZ_PACK,
            "dlcpack" to DlcType.DLC_PACK,
            "collection" to DlcType.COLLECTION,
            "config" to DlcType.UNKNOWN,
            "others" to DlcType.UNKNOWN,
        )

        fun parseTypeString(raw: String?): DlcType? {
            if (raw == null) {
                return null
            }
            return TYPE_MAP[raw.lowercase(Locale.ROOT)]
        }

        fun toTypeString(type: DlcType?): String {
            if (type == null) {
                return "others"
            }
            return when (type) {
                DlcType.MOD -> "mod"
                DlcType.RESOURCE_PACK -> "resourcepack"
                DlcType.DATA_PACK -> "datapack"
                DlcType.TACZ_PACK -> "gunpack"
                DlcType.DLC_PACK -> "dlcpack"
                DlcType.COLLECTION -> "collection"
                DlcType.UNKNOWN -> "others"
            }
        }

        fun parseType(raw: String?): DlcType? {
            return parseTypeString(raw)
        }

        private fun parseStringList(element: DcValue?): List<String> {
            if (element == null || element.isNull) return emptyList()
            val result = ArrayList<String>()
            fun add(value: String?) {
                value?.split(',', '\n', '\r')?.forEach { token ->
                    val trimmed = token.trim()
                    if (trimmed.isNotBlank() && !result.contains(trimmed)) result.add(trimmed)
                }
            }
            when {
                element.isScalar -> add(element.asString())
                element is DcArray -> element.forEach { value -> if (value.isScalar) add(value.asString()) }
                element is DcObject -> element.entrySet().forEach { (key, value) ->
                    if (value.isScalar) add(if (value.asString().isBlank()) key else value.asString()) else if (value.isNull) add(key)
                }
            }
            return result
        }

        private fun parseRemoteEntries(remote: DcObject?): List<DcObject> {
            if (remote == null) return emptyList()
            val result = ArrayList<DcObject>()
            for ((identifier, value) in remote.entrySet()) {
                val obj = value as? DcObject ?: continue
                val copy = obj.deepCopy()
                if (!copy.has("identifier")) copy.put("identifier", identifier)
                result.add(copy)
            }
            return result
        }
    }
}
