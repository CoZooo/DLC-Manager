package com.cozooo.dlc_manager.client.remote

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcTooltipLoader
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.core.ensureParentDirectories
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.name
import kotlin.io.path.visitFileTree
import kotlin.io.path.walk

object DlcRemoteLoader {
    @OptIn(ExperimentalPathApi::class)
    @JvmStatic
    fun load(dlcRoot: Path?): List<DlcRemoteEntry> {
        if (dlcRoot == null) {
            return emptyList()
        }
        val remoteRoot = ensureRemoteRoot(dlcRoot)
        val redirectRoot = remoteRoot.resolve("redirect")
        if (!remoteRoot.isDirectory()) {
            return emptyList()
        }
        val entries = ArrayList<DlcRemoteEntry>()
        val selectedFiles = LinkedHashMap<String, Path>()
        try {
            remoteRoot.walk()
                .filter { it.isRegularFile() }
                .filter { path -> isRemoteConfigName(path.name) }
                .filter { path -> !path.normalize().startsWith(redirectRoot) }
                .forEach { path ->
                    val rel = remoteRoot.relativize(path).toString().replace('\\', '/')
                    val key = DlcDcFormatUtil.stripConfigExtension(rel)
                    val current = selectedFiles[key]
                    if (current == null || configPriority(path) > configPriority(current)) {
                        selectedFiles[key] = path
                    }
                }
        } catch (_: IOException) {
        }
        for (candidate in selectedFiles.values) {
            val entry = readEntry(candidate, dlcRoot, remoteRoot)
            if (entry != null) {
                entries.add(entry)
            }
        }
        linkIdentifierDependencies(entries)
        return entries
    }

    @JvmStatic
    fun loadSingle(configPath: Path?, dlcRoot: Path?): DlcRemoteEntry? {
        if (configPath == null || dlcRoot == null) {
            return null
        }
        val remoteRoot = ensureRemoteRoot(dlcRoot)
        val legacyRoot = dlcRoot.resolve("info").resolve("remote")
        if (!remoteRoot.isDirectory()) {
            return null
        }
        var resolved = configPath
        if (!resolved.exists()) {
            val alt = resolveConfigPathWithDc(resolved)
            if (alt != null && alt.exists()) {
                resolved = alt
            }
            try {
                val normalized = resolved.normalize()
                if (normalized.startsWith(legacyRoot.normalize())) {
                    val relative = legacyRoot.relativize(normalized)
                    resolved = remoteRoot.resolve(relative)
                }
            } catch (_: Exception) {
            }
            if (!resolved.exists()) {
                return null
            }
        }
        val dcAlt = DlcDcFormatUtil.toDcPath(resolved)
        if (dcAlt != null && dcAlt.exists()) {
            resolved = dcAlt
        }
        return readEntry(resolved, dlcRoot, remoteRoot)
    }

    private fun linkIdentifierDependencies(entries: List<DlcRemoteEntry>?) {
        if (entries == null || entries.isEmpty()) {
            return
        }
        val index = HashMap<String, DlcRemoteEntry>()
        for (entry in entries) {
            val identifier = entry.dlcIdentifier
            if (identifier.isNullOrBlank()) {
                continue
            }
            index.putIfAbsent(identifier, entry)
        }
        for (entry in entries) {
            val linked = ArrayList(entry.getRemoteDependencies())
            val seen = HashSet<String>()
            for (dep in linked) {
                val identifier = dep?.dlcIdentifier
                if (identifier != null) {
                    seen.add(identifier)
                }
            }
            for (depId in entry.getDependencyNames()) {
                if (depId.isNullOrBlank()) {
                    continue
                }
                if (seen.contains(depId)) {
                    continue
                }
                val depEntry = index[depId]
                if (depEntry != null && depEntry !== entry) {
                    linked.add(depEntry)
                    seen.add(depId)
                }
            }
            entry.setRemoteDependencies(linked)
        }
    }

    private fun readEntry(path: Path, dlcRoot: Path, remoteRoot: Path): DlcRemoteEntry? {
        if (!isRemoteConfigName(path.fileName.toString())) return null
        val obj = readConfigObject(path) ?: return null
        val fileName = DlcDcFormatUtil.stripConfigExtension(path.fileName.toString())
        val relative = remoteRoot.relativize(path)
        val parent = relative.parent
        val baseDir = dlcRoot.resolve(parent?.toString() ?: "")
        val normalized = normalizeRemoteObject(obj, fileName, dlcRoot, baseDir) ?: return null
        val entry = normalized.entry
        var finalPath = path
        if (entry.fileNameHint.isNullOrBlank()) {
            entry.fileNameHint = fileName
        }
        val isDc = DlcDcFormatUtil.isDcName(path.fileName.toString())
        if (isDc) {
            if (needsKeyMigration(obj)) {
                DlcDcFormatUtil.write(path, normalized.ordered)
            }
        } else {
            val dcPath = DlcDcFormatUtil.toDcPath(path)
            val migratedToDc = dcPath != null && DlcDcFormatUtil.write(dcPath, normalized.ordered)
            if (migratedToDc) {
                finalPath = dcPath
                try {
                    path.deleteIfExists()
                } catch (_: IOException) {
                }
            }
        }
        entry.configPath = finalPath
        return entry
    }

    private fun readConfigObject(path: Path?): DcObject? {
        if (path == null || path.fileName == null) {
            return null
        }
        return if (DlcDcFormatUtil.isDcName(path.name)) DlcDcFormatUtil.read(path) else null
    }

    private fun isRemoteConfigName(fileName: String): Boolean = DlcDcFormatUtil.isDcName(fileName) && !DlcDcFormatUtil.FOLDER_METADATA_FILE_NAME.equals(fileName, true)

    private fun configPriority(path: Path?): Int {
        if (path == null || path.fileName == null) {
            return 0
        }
        val name = path.fileName.toString().lowercase()
        if (name.endsWith(DlcDcFormatUtil.DC_EXTENSION)) {
            return 2
        }
        return 0
    }

    private fun resolveConfigPathWithDc(path: Path?): Path? {
        if (path == null) {
            return null
        }
        if (path.fileName == null) {
            return path
        }
        val name = path.fileName.toString()
        if (DlcDcFormatUtil.isDcName(name)) {
            val dc = DlcDcFormatUtil.toDcPath(path)
            if (dc != null && dc.exists()) {
                return dc
            }
            return path
        }
        val dir = path.parent ?: return null
        val dc = dir.resolve(name + DlcDcFormatUtil.DC_EXTENSION)
        if (dc.exists()) {
            return dc
        }
        return dc
    }

    private fun ensureRemoteRoot(dlcRoot: Path): Path {
        val remoteRoot = dlcRoot.resolve("remote")
        val legacyRoot = dlcRoot.resolve("info").resolve("remote")
        if (!remoteRoot.exists() && legacyRoot.isDirectory()) {
            moveLegacyRemote(legacyRoot, remoteRoot)
        } else if (legacyRoot.isDirectory()) {
            moveLegacyRemote(legacyRoot, remoteRoot)
        }
        return remoteRoot
    }

    @OptIn(ExperimentalPathApi::class)
    private fun moveLegacyRemote(legacyRoot: Path, remoteRoot: Path) {
        try {
            remoteRoot.createDirectories()
        } catch (_: IOException) {
            return
        }
        try {
            legacyRoot.visitFileTree {
                onVisitFile { file, _ ->
                    val relative = legacyRoot.relativize(file)
                    val target = remoteRoot.resolve(relative)
                    if (!target.exists()) {
                        target.ensureParentDirectories()
                        file.moveTo(target, overwrite = true)
                    } else {
                        file.deleteIfExists()
                    }
                    FileVisitResult.CONTINUE
                }

                onPostVisitDirectory { dir, _ ->
                    if (dir != legacyRoot) {
                        dir.deleteIfExists()
                    }
                    FileVisitResult.CONTINUE
                }
            }
            legacyRoot.deleteIfExists()
        } catch (_: IOException) {
        }
    }

    private fun normalizeRemoteObject(obj: DcObject?, fallbackName: String?, dlcRoot: Path, baseDir: Path): NormalizedRemote? {
        if (obj == null) {
            return null
        }
        val directUrls = getDirectUrls(obj)
        val directUrl = if (directUrls.isEmpty()) getString(obj, "directUrl") else directUrls[0]
        val projectId = getString(obj, "modrinth_projectid")
        val versionId = getString(obj, "modrinth_versionid")
        val curseProjectId = getString(obj, "curseforge_projectid")
        val curseFileId = getString(obj, "curseforge_fileid")
        val priority = DlcDownloadCandidate.readPriority(obj)
        var fileName = getString(obj, "source")
        var appliedTarget = getString(obj, "target")
        val redirectUrl = getString(obj, "RedirectUrl")
        if (appliedTarget != null) {
            appliedTarget = appliedTarget.trim()
        }
        val fileNameExplicit = !fileName.isNullOrBlank()
        var nameFallback = fallbackName
        if (nameFallback.isNullOrBlank()) {
            nameFallback = when {
                !directUrl.isNullOrBlank() -> extractFileName(directUrl)
                !projectId.isNullOrBlank() -> projectId
                !curseProjectId.isNullOrBlank() -> curseProjectId
                else -> nameFallback
            }
        }
        var identifier = resolveIdentifier(obj, nameFallback)
        if (fileName.isNullOrBlank()) {
            if (!directUrl.isNullOrBlank()) {
                fileName = extractFileName(directUrl)
            }
            if (fileName.isNullOrBlank()) {
                fileName = nameFallback
            }
        }
        var displayObj = sanitizeLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "DisplayName"))
        if (displayObj.isEmpty) {
            displayObj = DcObject()
            displayObj.put("en_us", nameFallback ?: "")
        }
        if (identifier.isNullOrBlank()) {
            identifier = nameFallback ?: ""
        }
        val tipObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "tip")?.deepCopy() ?: DcObject()
        val typeRaw = getString(obj, "type")
        var type = DlcTooltipLoader.parseTypeString(typeRaw)
        if (type == null) {
            type = DlcType.MOD
        }
        var hidden = getBoolean(obj, "hidden", false)
        val allowEnableByAll = getBoolean(obj, "AllowEnableByAll", true)
        val alarm = getBoolean(obj, "alarm", false)
        if (type == DlcType.DLC_PACK) {
            hidden = true
        }

        val deps = normalizeDependencies(DlcDcConfigIO.getIgnoreCase(obj, "dependencies"), dlcRoot, baseDir)
        val conflicts = normalizeConflicts(DlcDcConfigIO.getIgnoreCase(obj, "conflicts"))

        val ordered = DcObject()
        ordered.put("curseforge_projectid", curseProjectId ?: "")
        ordered.put("curseforge_fileid", curseFileId ?: "")
        ordered.put("modrinth_projectid", projectId ?: "")
        ordered.put("modrinth_versionid", versionId ?: "")
        if (directUrls.size > 1) {
            val urls = DcArray()
            for (url in directUrls) {
                urls.add(url)
            }
            ordered.put("directUrl", urls)
        } else {
            ordered.put("directUrl", directUrl ?: "")
        }
        ordered.put("priority", if (priority.isBlank()) "curseforge" else priority)
        ordered.put("identifier", identifier)
        ordered.put("type", DlcTooltipLoader.toTypeString(type))
        if (!appliedTarget.isNullOrBlank()) {
            ordered.put("target", appliedTarget)
        }
        if (!redirectUrl.isNullOrBlank()) {
            ordered.put("RedirectUrl", redirectUrl)
        }
        if (!fileName.isNullOrBlank()) {
            ordered.put("source", fileName)
        }
        ordered.put("hidden", hidden)
        ordered.put("AllowEnableByAll", allowEnableByAll)
        ordered.put("dependencies", deps.element)
        ordered.put("conflicts", conflicts.element)
        ordered.put("DisplayName", displayObj)
        ordered.put("alarm", alarm)
        ordered.put("tip", tipObj)

        for ((key, value) in obj.entrySet()) {
            if (key == null || ordered.has(key)) {
                continue
            }
            if ("platform".equals(key, ignoreCase = true) || "projectid".equals(key, ignoreCase = true) || "version".equals(key, ignoreCase = true)
                || "modid".equals(key, ignoreCase = true)
                || "identifier".equals(key, ignoreCase = true)
            ) {
                continue
            }
            ordered.put(key, value?.deepCopy() ?: DcValue.nullValue())
        }

        val entry = DlcRemoteEntry(null, dlcRoot, baseDir, nameFallback)
        val directElement = ordered.get("directUrl")
        if (directElement is DcArray) {
            val urls = ArrayList<String>()
            for (el in directElement) {
                if (el != null && el.isScalar) {
                    val url = el.asString()
                    if (!url.isNullOrBlank()) {
                        urls.add(url)
                    }
                }
            }
            entry.setDirectUrls(urls)
        } else {
            entry.directUrl = ordered.getString("directUrl")
        }
        entry.modrinthProjectId = ordered.getString("modrinth_projectid")
        entry.modrinthVersionId = ordered.getString("modrinth_versionid")
        entry.curseforgeProjectId = ordered.getString("curseforge_projectid")
        entry.curseforgeFileId = ordered.getString("curseforge_fileid")
        entry.setDownloadPriority(ordered.getString("priority"))
        entry.dlcIdentifier = ordered.getString("identifier")
        var resolvedFileName = fileName
        if (resolvedFileName.isNullOrBlank()) {
            resolvedFileName = nameFallback
        }
        entry.fileNameHint = resolvedFileName
        entry.isFileNameExplicit = fileNameExplicit
        entry.type = type
        entry.isConfigType = "config".equals(typeRaw?.trim(), ignoreCase = true)
        entry.appliedTargetRaw = appliedTarget
        entry.setMatchMode(getString(obj, "mode"))
        entry.redirectUrl = redirectUrl
        entry.isHidden = hidden
        entry.isAllowEnableByAll = allowEnableByAll
        entry.setDependencyNames(deps.names)
        entry.setConflictNames(conflicts.names)
        entry.setRemoteDependencies(deps.entries)
        entry.setDisplayNames(readLocalized(displayObj))
        entry.setTips(readLocalized(tipObj))
        entry.setAlarmTips(if (alarm) readLocalized(DlcDcConfigIO.getObjectIgnoreCase(obj, "Alarm")) else emptyMap())
        entry.isAlarm = alarm
        return NormalizedRemote(entry, ordered)
    }

    private fun normalizeDependencies(element: DcValue?, dlcRoot: Path, baseDir: Path): DependencyResult {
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
                val childResult = normalizeDependencies(child, dlcRoot, baseDir)
                array.add(childResult.element)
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
            if (isRemoteConfigObject(element)) {
                val normalized = normalizeRemoteObject(element, null, dlcRoot, baseDir)
                if (normalized != null) {
                    result.element = normalized.ordered
                    result.entries.add(normalized.entry)
                    val identifier = normalized.entry.dlcIdentifier
                    if (!identifier.isNullOrBlank()) {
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
                    val normalized = normalizeRemoteObject(value, key, dlcRoot, baseDir)
                    if (normalized != null) {
                        ordered.put(key, normalized.ordered)
                        result.entries.add(normalized.entry)
                        val identifier = normalized.entry.dlcIdentifier
                        if (!identifier.isNullOrBlank()) {
                            result.names.add(identifier)
                        }
                    } else {
                        ordered.put(key, value.deepCopy())
                    }
                } else if (value is DcArray) {
                    val childResult = normalizeDependencies(value, dlcRoot, baseDir)
                    ordered.put(key, childResult.element)
                    result.names.addAll(childResult.names)
                    result.entries.addAll(childResult.entries)
                } else {
                    ordered.put(key, value.deepCopy())
                }
            }
            result.element = ordered
            return result
        }
        result.element = DcString.of("")
        return result
    }

    private fun normalizeConflicts(element: DcValue?): DependencyResult {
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
                val childResult = normalizeConflicts(child)
                array.add(childResult.element)
                result.names.addAll(childResult.names)
            }
            result.element = array
            return result
        }
        if (element is DcObject) {
            if (isIdentifierOnlyObject(element)) {
                val name = resolveIdentifier(element, null)
                result.element = DcString.of(name ?: "")
                result.names.addAll(splitNames(name))
                return result
            }
            val ordered = DcObject()
            for ((key, value) in element.entrySet()) {
                if (value == null || value.isNull) {
                    continue
                }
                if (value.isScalar) {
                    val raw = value.asString()
                    if (raw.isBlank()) {
                        continue
                    }
                    ordered.put(key, raw)
                    result.names.addAll(splitNames(raw))
                    continue
                }
                if (value is DcArray) {
                    val childResult = normalizeConflicts(value)
                    ordered.put(key, childResult.element)
                    result.names.addAll(childResult.names)
                    continue
                }
                if (value is DcObject) {
                    val identifier = resolveIdentifier(value, key)
                    val name = if (identifier.isNullOrBlank()) key else identifier
                    if (!name.isNullOrBlank()) {
                        ordered.put(key, name)
                        result.names.add(name)
                    }
                }
            }
            result.element = ordered
            return result
        }
        result.element = DcString.of("")
        return result
    }

    private fun splitNames(raw: String?): List<String> {
        if (raw.isNullOrBlank()) {
            return emptyList()
        }
        val names = ArrayList<String>()
        for (part in raw.split(Regex("[\\n\\r,]+"))) {
            val trimmed = part.trim()
            if (trimmed.isNotEmpty()) {
                names.add(trimmed)
            }
        }
        return names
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

    private fun extractFileName(url: String?): String? {
        if (url == null) {
            return null
        }
        var cleaned = DlcDownloadUtil.stripQuery(url)
        if (cleaned.isNullOrBlank()) {
            cleaned = url
        }
        val idx = cleaned.lastIndexOf('/')
        if (idx >= 0 && idx + 1 < cleaned.length) {
            return DlcDownloadUtil.decodeUrlPathSegment(cleaned.substring(idx + 1))
        }
        return cleaned
    }

    private fun isIdentifierOnlyObject(obj: DcObject?): Boolean {
        if (obj == null) {
            return false
        }
        val hasIdentifier = DlcDcConfigIO.hasIgnoreCase(obj, "identifier")
            || DlcDcConfigIO.hasIgnoreCase(obj, "source")
            || DlcDcConfigIO.hasIgnoreCase(obj, "name")
        if (!hasIdentifier) {
            return false
        }
        for ((key, _) in obj.entrySet()) {
            if ("identifier".equals(key, ignoreCase = true)
                || "source".equals(key, ignoreCase = true)
                || "name".equals(key, ignoreCase = true)
            ) {
                continue
            }
            return false
        }
        return true
    }

    private fun resolveIdentifier(obj: DcObject?, fallback: String?): String? {
        if (obj == null) {
            return fallback
        }
        var identifier = getString(obj, "identifier")
        if (identifier.isNullOrBlank()) {
            identifier = getString(obj, "source")
        }
        if (identifier.isNullOrBlank()) {
            identifier = getString(obj, "name")
        }
        if (identifier.isNullOrBlank()) {
            identifier = fallback
        }
        return identifier
    }

    private fun isRemoteConfigObject(obj: DcObject?): Boolean {
        if (obj == null) {
            return false
        }
        return DlcDcConfigIO.hasIgnoreCase(obj, "directUrl")
            || DlcDcConfigIO.hasIgnoreCase(obj, "modrinth_projectid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "modrinth_versionid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "curseforge_projectid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "curseforge_fileid")
            || DlcDcConfigIO.hasIgnoreCase(obj, "identifier")
            || DlcDcConfigIO.hasIgnoreCase(obj, "source")
            || DlcDcConfigIO.hasIgnoreCase(obj, "type")
            || DlcDcConfigIO.hasIgnoreCase(obj, "target")
            || DlcDcConfigIO.hasIgnoreCase(obj, "DisplayName")
            || DlcDcConfigIO.hasIgnoreCase(obj, "tip")
            || DlcDcConfigIO.hasIgnoreCase(obj, "hidden")
            || DlcDcConfigIO.hasIgnoreCase(obj, "AllowEnableByAll")
            || DlcDcConfigIO.hasIgnoreCase(obj, "dependencies")
            || DlcDcConfigIO.hasIgnoreCase(obj, "conflicts")
            || DlcDcConfigIO.hasIgnoreCase(obj, "alarm")
    }

    private fun needsKeyMigration(obj: DcObject?): Boolean {
        if (obj == null) {
            return false
        }
        return !DlcDcConfigIO.hasIgnoreCase(obj, "source") || !DlcDcConfigIO.hasIgnoreCase(obj, "identifier")
    }

    private fun getString(obj: DcObject?, key: String): String? = DlcDcConfigIO.getStringIgnoreCase(obj, key)

    private fun getBoolean(obj: DcObject?, key: String, fallback: Boolean): Boolean = DlcDcConfigIO.getBooleanIgnoreCase(obj, key, fallback)

    private fun sanitizeLocalized(obj: DcObject?): DcObject {
        val result = DcObject()
        if (obj == null) {
            return result
        }
        for ((key, value) in obj.entrySet()) {
            if (value.isScalar) {
                val lang = DlcDcConfigIO.normalizeLangKey(key)
                if (lang != null) {
                    result.put(lang, value.asString())
                }
            }
        }
        return result
    }

    private fun readLocalized(obj: DcObject?): Map<String, String> {
        val values = HashMap<String, String>()
        if (obj == null) {
            return values
        }
        for ((key, value) in obj.entrySet()) {
            if (value.isScalar) {
                val lang = DlcDcConfigIO.normalizeLangKey(key)
                if (lang != null) {
                    values[lang] = value.asString()
                }
            }
        }
        return values
    }

    private class DependencyResult {
        var element: DcValue = DcString.of("")
        val names: MutableList<String> = ArrayList()
        val entries: MutableList<DlcRemoteEntry> = ArrayList()
    }

    private class NormalizedRemote(
        val entry: DlcRemoteEntry,
        val ordered: DcObject,
    )
}
