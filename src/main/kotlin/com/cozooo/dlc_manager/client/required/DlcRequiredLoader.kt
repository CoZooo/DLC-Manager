package com.cozooo.dlc_manager.client.required

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.useDirectoryEntries

object DlcRequiredLoader {
    @JvmStatic
    fun load(dlcRoot: Path?): List<DlcRequiredEntry> {
        val entries = ArrayList<DlcRequiredEntry>()
        if (dlcRoot == null) {
            return entries
        }
        val requiredDir = dlcRoot.resolve("required")
        if (!requiredDir.exists()) {
            return entries
        }
        try {
            requiredDir.useDirectoryEntries { stream ->
                for (path in stream) {
                    val fileName = path.fileName?.toString() ?: continue
                    if (!DlcDcFormatUtil.isDcName(fileName)) {
                        continue
                    }
                    if (isNoticeConfig(fileName)) {
                        continue
                    }
                    val entry = readEntry(path, requiredDir)
                    if (entry != null) {
                        entries.add(entry)
                    }
                }
            }
        } catch (_: IOException) {
        }
        return entries
    }

    @JvmStatic
    fun loadSingle(configPath: Path?, dlcRoot: Path?): DlcRequiredEntry? {
        if (configPath == null || dlcRoot == null) {
            return null
        }
        val requiredDir = dlcRoot.resolve("required")
        if (!requiredDir.isDirectory()) {
            return null
        }
        val resolvedConfigPath = resolveExistingConfigPath(configPath)
        if (resolvedConfigPath == null || !resolvedConfigPath.exists()) {
            return null
        }
        return readEntry(resolvedConfigPath, requiredDir)
    }

    private fun readEntry(path: Path?, requiredDir: Path): DlcRequiredEntry? {
        if (path == null) {
            return null
        }
        val obj = readConfigObject(path) ?: return null
        val normalized = normalizeRequiredObject(obj, requiredDir, path, null) ?: return null
        return normalized.entry
    }

    private fun readConfigObject(path: Path?): DcObject? {
        if (path == null || path.fileName == null) {
            return null
        }
        if (DlcDcFormatUtil.isDcName(path.fileName.toString())) {
            return DlcDcFormatUtil.read(path)
        }
        return null
    }

    private fun resolveExistingConfigPath(configPath: Path?): Path? {
        if (configPath == null || configPath.fileName == null) {
            return configPath
        }
        if (configPath.exists()) {
            return configPath
        }
        val name = configPath.fileName.toString()
        val base = DlcDcFormatUtil.stripConfigExtension(name)
        val parent = configPath.parent ?: return configPath
        val dc = parent.resolve(base + DlcDcFormatUtil.DC_EXTENSION)
        if (dc.exists()) {
            return dc
        }
        return configPath
    }

    private fun isNoticeConfig(fileName: String?): Boolean {
        if (fileName.isNullOrBlank()) {
            return false
        }
        return "notice".equals(DlcDcFormatUtil.stripConfigExtension(fileName), ignoreCase = true)
    }

    @JvmStatic
    fun fromDcObject(obj: DcObject?, requiredDir: Path?, configPath: Path?, defaultIdentifier: String?): DlcRequiredEntry? {
        if (obj == null) {
            return null
        }
        val entry = DlcRequiredEntry(configPath, requiredDir)
        entry.setMatchMode(getString(obj, "mode"))
        if (!defaultIdentifier.isNullOrBlank()) {
            entry.setIdentifier(defaultIdentifier)
        }
        val identifier = getString(obj, "identifier")
        if (!identifier.isNullOrBlank()) {
            entry.setIdentifier(identifier)
        }
        val fileName = getString(obj, "source")
        if (!fileName.isNullOrBlank()) {
            entry.requiredFileName = fileName
        }
        val directUrls = getDirectUrls(obj)
        if (directUrls.isNotEmpty()) {
            entry.setDirectUrls(directUrls)
        } else {
            val directUrl = getString(obj, "directUrl")
            if (!directUrl.isNullOrBlank()) {
                entry.directUrl = directUrl
            }
        }
        val modrinthProjectId = getString(obj, "modrinth_projectid")
        if (!modrinthProjectId.isNullOrBlank()) {
            entry.modrinthProjectId = modrinthProjectId
        }
        val modrinthVersionId = getString(obj, "modrinth_versionid")
        if (!modrinthVersionId.isNullOrBlank()) {
            entry.modrinthVersionId = modrinthVersionId
        }
        val curseProjectId = getString(obj, "curseforge_projectid")
        if (!curseProjectId.isNullOrBlank()) {
            entry.curseforgeProjectId = curseProjectId
        }
        val curseFileId = getString(obj, "curseforge_fileid")
        if (!curseFileId.isNullOrBlank()) {
            entry.curseforgeFileId = curseFileId
        }
        val priority = DlcDownloadCandidate.readPriority(obj)
        if (priority.isNotBlank()) {
            entry.setDownloadPriority(priority)
        }
        val applied = getString(obj, "target")
        entry.appliedTargetRaw = applied ?: ""
        val unzip = DlcDcConfigIO.getIgnoreCase(obj, "unzip")
        entry.isUnzip = unzip is DcBoolean && unzip.value()
        val depsElement = DlcDcConfigIO.getIgnoreCase(obj, "dependencies")
        if (depsElement != null) {
            parseDependencies(depsElement, entry, requiredDir)
        }
        return entry
    }

    private fun parseDependencies(element: DcValue?, entry: DlcRequiredEntry?, requiredDir: Path?) {
        if (element == null || element.isNull || entry == null) {
            return
        }
        if (element.isScalar) {
            val raw = element.asString()
            if (raw != null) {
                for (part in raw.split(",")) {
                    val id = part.trim()
                    if (id.isNotBlank()) {
                        entry.addDependency(DlcRequiredDependency(id, null))
                    }
                }
            }
            return
        }
        if (element is DcArray) {
            for (value in element) {
                parseDependencyValue(null, value, entry, requiredDir)
            }
            return
        }
        if (element is DcObject) {
            for ((key, value) in element.entrySet()) {
                parseDependencyValue(key, value, entry, requiredDir)
            }
        }
    }

    private fun parseDependencyValue(key: String?, value: DcValue?, owner: DlcRequiredEntry?, requiredDir: Path?) {
        if (value == null || value.isNull || owner == null) {
            return
        }
        if (value.isScalar) {
            var raw = value.asString()
            if (raw.isNullOrBlank() && key != null) {
                raw = key
            }
            if (raw != null) {
                for (part in raw.split(",")) {
                    val id = part.trim()
                    if (id.isNotBlank()) {
                        owner.addDependency(DlcRequiredDependency(id, null))
                    }
                }
            }
            return
        }
        if (value !is DcObject) {
            return
        }
        var identifier = key
        val resolved = getString(value, "identifier")
        if (!resolved.isNullOrBlank()) {
            identifier = resolved
        }
        val depEntry = fromDcObject(value, requiredDir, null, identifier)
        var depId = depEntry?.getIdentifier()
        if (depId.isNullOrBlank()) {
            depId = identifier
        }
        owner.addDependency(DlcRequiredDependency(depId, depEntry))
    }

    private fun getDirectUrls(obj: DcObject?): List<String> {
        if (obj == null) {
            return emptyList()
        }
        val element = DlcDcConfigIO.getIgnoreCase(obj, "directUrl") ?: return emptyList()
        val urls = ArrayList<String>()
        if (element.isScalar) {
            val url = element.asString()
            if (!url.isNullOrBlank()) {
                urls.add(url.trim())
            }
            return urls
        }
        if (element is DcArray) {
            for (item in element) {
                if (item != null && item.isScalar) {
                    val url = item.asString()
                    if (!url.isNullOrBlank()) {
                        urls.add(url.trim())
                    }
                }
            }
        }
        return urls
    }

    private fun normalizeRequiredObject(obj: DcObject?, requiredDir: Path?, configPath: Path?, defaultIdentifier: String?): NormalizedRequired? {
        if (obj == null) {
            return null
        }
        val entry = fromDcObject(obj, requiredDir, configPath, defaultIdentifier) ?: return null
        val curseProjectId = entry.curseforgeProjectId
        val curseFileId = entry.curseforgeFileId
        val modrinthProjectId = entry.modrinthProjectId
        val modrinthVersionId = entry.modrinthVersionId
        val directUrls = entry.directUrls
        val directUrl = if (directUrls.isEmpty()) "" else directUrls[0]
        val priority = entry.downloadPriority
        val identifier = entry.getIdentifier()
        val fileName = entry.requiredFileName
        val appliedTarget = entry.appliedTargetRaw
        val deps = normalizeDependencies(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"), requiredDir)
        val ordered = DcObject()
        ordered.put("curseforge_projectid", curseProjectId ?: "")
        ordered.put("curseforge_fileid", curseFileId ?: "")
        ordered.put("modrinth_projectid", modrinthProjectId ?: "")
        ordered.put("modrinth_versionid", modrinthVersionId ?: "")
        if (directUrls.size > 1) {
            val urls = DcArray()
            for (url in directUrls) {
                urls.add(url)
            }
            ordered.put("directUrl", urls)
        } else {
            ordered.put("directUrl", directUrl)
        }
        ordered.put("priority", if (priority.isNullOrBlank()) "curseforge" else priority)
        ordered.put("identifier", identifier)
        if (!fileName.isNullOrBlank()) {
            ordered.put("source", fileName)
        }
        ordered.put("target", appliedTarget ?: "")
        ordered.put("dependencies", deps.element ?: DcString.of(""))

        for ((key, value) in obj.entrySet()) {
            if (key == null || ordered.has(key)) {
                continue
            }
            ordered.put(key, value?.deepCopy() ?: DcValue.nullValue())
        }
        return NormalizedRequired(entry, ordered)
    }

    private class NormalizedRequired(
        var entry: DlcRequiredEntry,
        var ordered: DcObject,
    )

    private fun normalizeDependencies(element: DcValue?, requiredDir: Path?): DependencyResult {
        val result = DependencyResult()
        if (element == null || element.isNull) {
            result.element = DcString.of("")
            return result
        }
        if (element.isScalar) {
            val raw = element.asString()
            result.element = DcString.of(raw)
            result.names.addAll(splitNames(raw))
            return result
        }
        if (element is DcArray) {
            val array = DcArray()
            for (child in element) {
                if (child == null || child.isNull) {
                    continue
                }
                if (child.isScalar) {
                    val raw = child.asString()
                    array.add(DcString.of(raw))
                    result.names.addAll(splitNames(raw))
                    continue
                }
                if (child is DcObject) {
                    if (isIdentifierOnlyObject(child)) {
                        val identifier = resolveIdentifier(child, null)
                        val ordered = DcObject()
                        ordered.put("identifier", identifier ?: "")
                        array.add(ordered)
                        if (!identifier.isNullOrBlank()) {
                            result.names.add(identifier)
                        }
                        continue
                    }
                    if (isRequiredConfigObject(child)) {
                        val normalized = normalizeRequiredObject(child, requiredDir, null, null)
                        if (normalized != null) {
                            array.add(normalized.ordered)
                            result.entries.add(normalized.entry)
                            val identifier = normalized.entry.getIdentifier()
                            if (identifier.isNotBlank()) {
                                result.names.add(identifier)
                            }
                        }
                        continue
                    }
                }
                val childResult = normalizeDependencies(child, requiredDir)
                array.add(childResult.element ?: DcString.of(""))
                result.names.addAll(childResult.names)
                result.entries.addAll(childResult.entries)
            }
            result.element = array
            return result
        }
        if (element is DcObject) {
            if (isIdentifierOnlyObject(element)) {
                val identifier = resolveIdentifier(element, null)
                val ordered = DcObject()
                ordered.put("identifier", identifier ?: "")
                result.element = ordered
                if (!identifier.isNullOrBlank()) {
                    result.names.add(identifier)
                }
                return result
            }
            if (isRequiredConfigObject(element)) {
                val normalized = normalizeRequiredObject(element, requiredDir, null, null)
                if (normalized != null) {
                    result.element = normalized.ordered
                    result.entries.add(normalized.entry)
                    val identifier = normalized.entry.getIdentifier()
                    if (identifier.isNotBlank()) {
                        result.names.add(identifier)
                    }
                } else {
                    result.element = DcString.of("")
                }
                return result
            }
            val ordered = DcObject()
            for ((key, value) in element.entrySet()) {
                if (value == null || value.isNull) {
                    continue
                }
                if (value.isScalar) {
                    if (value is DcString) {
                        val raw = value.asString()
                        if (raw.isBlank()) {
                            continue
                        }
                        val childOrdered = DcObject()
                        childOrdered.put("identifier", raw)
                        ordered.put(key, childOrdered)
                        result.names.add(raw)
                    } else {
                        ordered.put(key, value.deepCopy())
                    }
                    continue
                }
                if (value is DcObject) {
                    if (isIdentifierOnlyObject(value)) {
                        val identifier = resolveIdentifier(value, key)
                        val childOrdered = DcObject()
                        childOrdered.put("identifier", identifier ?: "")
                        ordered.put(key, childOrdered)
                        if (!identifier.isNullOrBlank()) {
                            result.names.add(identifier)
                        }
                        continue
                    }
                    if (isRequiredConfigObject(value)) {
                        val normalized = normalizeRequiredObject(value, requiredDir, null, key)
                        if (normalized != null) {
                            ordered.put(key, normalized.ordered)
                            result.entries.add(normalized.entry)
                            val identifier = normalized.entry.getIdentifier()
                            if (identifier.isNotBlank()) {
                                result.names.add(identifier)
                            }
                        }
                        continue
                    }
                    if (!key.isNullOrBlank()) {
                        val childOrdered = DcObject()
                        childOrdered.put("identifier", key)
                        ordered.put(key, childOrdered)
                        result.names.add(key)
                        continue
                    }
                }
                val childResult = normalizeDependencies(value, requiredDir)
                ordered.put(key, childResult.element ?: DcString.of(""))
                result.names.addAll(childResult.names)
                result.entries.addAll(childResult.entries)
            }
            result.element = ordered
            return result
        }
        result.element = DcString.of("")
        return result
    }

    private fun isRequiredConfigObject(obj: DcObject?): Boolean {
        if (obj == null) {
            return false
        }
        for (key in obj.keySet()) {
            val lowered = key?.lowercase() ?: continue
            if (lowered == "modrinth_projectid"
                || lowered == "modrinth_versionid"
                || lowered == "directurl"
                || lowered == "curseforge_projectid"
                || lowered == "curseforge_fileid"
                || lowered == "priority"
                || lowered == "identifier"
                || lowered == "source"
                || lowered == "file_name"
                || lowered == "target"
                || lowered == "appliedtarget"
                || lowered == "dependencies"
            ) {
                return true
            }
        }
        return false
    }

    private fun isIdentifierOnlyObject(obj: DcObject?): Boolean {
        if (obj == null || obj.size() != 1) {
            return false
        }
        val value = getString(obj, "identifier")
        return !value.isNullOrBlank()
    }

    private fun resolveIdentifier(obj: DcObject?, fallback: String?): String? {
        val value = getString(obj, "identifier")
        if (!value.isNullOrBlank()) {
            return value
        }
        return fallback
    }

    private fun splitNames(raw: String?): List<String> {
        val names = ArrayList<String>()
        if (raw == null) {
            return names
        }
        for (part in raw.split(",")) {
            val value = part.trim()
            if (value.isNotBlank()) {
                names.add(value)
            }
        }
        return names
    }

    private fun getString(obj: DcObject?, key: String): String? = DlcDcConfigIO.getStringIgnoreCase(obj, key)

    private class DependencyResult {
        var element: DcValue? = null
        val names: MutableList<String> = ArrayList()
        val entries: MutableList<DlcRequiredEntry> = ArrayList()
    }
}
