package com.cozooo.dlc_manager.core

import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry
import com.cozooo.dlc_manager.client.remote.DlcRemoteLoader
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Path
import java.util.EnumMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.visitFileTree

class DlcScanner {
    fun scan(): MutableMap<DlcType?, MutableList<DlcItem?>?> {
        return scan(false)
    }

    fun scan(detectInstalledState: Boolean): MutableMap<DlcType?, MutableList<DlcItem?>?> {
        DlcFileMatch.beginScan()
        try {
            val grouped: MutableMap<DlcType?, MutableList<DlcItem?>?> = EnumMap<DlcType, MutableList<DlcItem?>?>(DlcType::class.java)
            for (type in DlcType.values()) {
                grouped[type] = ArrayList()
            }

            val roots = DlcConfig.getDlcRoots()
            val tooltipLoader = DlcTooltipLoader()
            val mainDlcRoot = if (roots.isEmpty()) null else roots[0]
            val mainInfoDir = mainDlcRoot?.resolve("info")
            val mainTooltips = if (mainDlcRoot == null) emptyMap() else tooltipLoader.loadTooltips(mainDlcRoot)
            val seen = HashSet<Path>()
            for (root in roots) {
                if (!root.exists() || seen.contains(root)) {
                    continue
                }
                seen.add(root)
                val tooltips = if (root == mainDlcRoot) mainTooltips else tooltipLoader.loadTooltips(root)
                scanRoot(grouped, root, tooltips, tooltipLoader, mainInfoDir, detectInstalledState)
            }

            finalizeCollectionIncludes(grouped)
            return grouped
        } finally { DlcFileMatch.endScan() }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun scanRoot(
        grouped: MutableMap<DlcType?, MutableList<DlcItem?>?>,
        root: Path,
        tooltips: Map<String, DlcTooltipLoader.TooltipData>,
        tooltipLoader: DlcTooltipLoader,
        infoDir: Path?,
        detectInstalledState: Boolean,
    ) {
        val localInfoDir = root.resolve("info")
        val localRequiredDir = root.resolve("required")
        val localRemoteDir = root.resolve("remote")
        val localPresetDir = root.resolve("preset")
        val localUpdateDir = root.resolve("update")
        val localTmpDir = DlcTmpPaths.root(root)
        val localLegacyTmpDir = DlcTmpPaths.legacyRoot(root)
        val groupedOwners = buildGroupedOwners(tooltips)
        val collectionSources = buildCollectionSources(root, tooltips)
        val remoteMetadata = buildRemoteMetadata(root)
        addCollectionItems(grouped, root, tooltips, detectInstalledState)
        try {
            root.visitFileTree {
                onPreVisitDirectory { dir, _ ->
                    if (dir.normalize().startsWith(root.resolve("downloaded/required").normalize())) return@onPreVisitDirectory FileVisitResult.SKIP_SUBTREE
                    if (root == dir) {
                        return@onPreVisitDirectory FileVisitResult.CONTINUE
                    }
                    if (isUnderInfoDir(dir, infoDir) || isUnderInfoDir(dir, localInfoDir)) {
                        return@onPreVisitDirectory FileVisitResult.SKIP_SUBTREE
                    }
                    if (isUnderRequiredDir(dir, localRequiredDir)) {
                        return@onPreVisitDirectory FileVisitResult.SKIP_SUBTREE
                    }
                    if (isUnderRemoteDir(dir, localRemoteDir)) {
                        return@onPreVisitDirectory FileVisitResult.SKIP_SUBTREE
                    }
                    if (isUnderPresetDir(dir, localPresetDir)) {
                        return@onPreVisitDirectory FileVisitResult.SKIP_SUBTREE
                    }
                    if (isUnderUpdateDir(dir, localUpdateDir) || isUnderUpdateDir(dir, localTmpDir) || isUnderUpdateDir(dir, localLegacyTmpDir)) {
                        return@onPreVisitDirectory FileVisitResult.SKIP_SUBTREE
                    }
                    if (collectionSources.contains(dir.normalize())) {
                        return@onPreVisitDirectory FileVisitResult.SKIP_SUBTREE
                    }

                    val relative = root.relativize(dir).toString().replace('\\', '/').removePrefix("downloaded/DLCs/")
                    val metadata = findTooltip(relative, dir.name, tooltips, remoteMetadata)
                    val type = if (metadata?.typeValid == true && metadata.type == DlcType.TACZ_PACK) DlcType.TACZ_PACK else classifyDirectory(dir)
                    if (type != null) {
                        addItem(grouped, root, dir, type, tooltips, remoteMetadata, tooltipLoader, infoDir, detectInstalledState)
                        return@onPreVisitDirectory FileVisitResult.SKIP_SUBTREE
                    }
                    FileVisitResult.CONTINUE
                }

                onVisitFile { file, _ ->
                    if (isUnderInfoDir(file, infoDir) || isUnderInfoDir(file, localInfoDir)) {
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    if (isUnderRequiredDir(file, localRequiredDir)) {
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    if (isUnderRemoteDir(file, localRemoteDir)) {
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    if (isUnderPresetDir(file, localPresetDir)) {
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    if (isUnderUpdateDir(file, localUpdateDir) || isUnderUpdateDir(file, localTmpDir) || isUnderUpdateDir(file, localLegacyTmpDir)) {
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    if (collectionSources.contains(file.normalize())) {
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    val name = file.name
                    if (DlcDcFormatUtil.FOLDER_METADATA_FILE_NAME.equals(name, true)) return@onVisitFile FileVisitResult.CONTINUE
                    val relative = root.relativize(file).toString().replace('\\', '/')
                    val owner = groupedOwners[relative]
                    if (owner != null && owner != name) {
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    if (name.endsWith(".jar")) {
                        addItem(grouped, root, file, DlcType.MOD, tooltips, remoteMetadata, tooltipLoader, infoDir, detectInstalledState)
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    if (name.endsWith(".zip")) {
                        val type = classifyZip(file)
                        addItem(grouped, root, file, type ?: DlcType.UNKNOWN, tooltips, remoteMetadata, tooltipLoader, infoDir, detectInstalledState)
                        return@onVisitFile FileVisitResult.CONTINUE
                    }
                    if (tooltips.containsKey(name) || remoteMetadata.contains(name)) {
                        addItem(grouped, root, file, DlcType.UNKNOWN, tooltips, remoteMetadata, tooltipLoader, infoDir, detectInstalledState)
                    }
                    FileVisitResult.CONTINUE
                }
            }
        } catch (_: IOException) {
        }
    }

    private fun addCollectionItems(
        grouped: MutableMap<DlcType?, MutableList<DlcItem?>?>,
        root: Path,
        tooltips: Map<String, DlcTooltipLoader.TooltipData>,
        detectInstalledState: Boolean,
    ) {
        val rootId = DlcPathUtil.toGameRelativePath(root).replace('\\', '/')
        for ((name, data) in tooltips) {
            if (data.type != DlcType.COLLECTION || data.source.isNullOrBlank()) continue
            val source = DlcCollectionSource.resolve(root, data.source) ?: continue
            val item = DlcItem(
                "collection:$rootId|$name",
                data.identifier.takeUnless { it.isNullOrBlank() } ?: name,
                name,
                DlcType.COLLECTION,
                source,
                emptyList<Path>(),
                null,
                false,
                data.tips,
                data.displayName.ifEmpty { mapOf("en_us" to name) },
                data.dependencies,
                data.conflicts,
                data.allowEnableByAll,
                data.hidden,
                false,
                data.alarm,
            )
            item.setAlarmTips(data.alarmTips)
            item.setCollectionIncludeIdentifiers(data.includes)
            item.setCollectionRemoteEntries(data.remoteEntries)
            item.setRedirectUrl(data.redirectUrl)
            item.setDlcRoot(root)
            item.setMatchMode(data.matchMode)
            if (detectInstalledState) {
                try {
                    val installed = DlcItemFiles.installed(item)
                    item.setEnabled(installed.isNotEmpty() || collectionStateStillPresent(item))
                    item.getAppliedTargets().addAll(installed)
                } catch (_: IOException) {
                    item.setEnabled(false)
                }
            } else {
                item.setEnabled(DlcStateConfig.getState(item.getId())?.enabled == true)
            }
            grouped[DlcType.COLLECTION]?.add(item)
        }
    }

    private fun finalizeCollectionIncludes(grouped: MutableMap<DlcType?, MutableList<DlcItem?>?>) {
        val byIdentifier = HashMap<String, DlcItem>()
        for (items in grouped.values) {
            for (item in items.orEmpty()) {
                val identifier = item?.getIdentifier()
                if (!identifier.isNullOrBlank()) byIdentifier.putIfAbsent(identifier, item)
            }
        }
        for (item in grouped[DlcType.COLLECTION].orEmpty().filterNotNull()) {
            val included = resolveIncludedItems(item, byIdentifier)
            item.setCollectionIncludedItems(included)
            for (entry in included) entry.setIncludedHidden(true)
        }
    }

    private fun resolveIncludedItems(item: DlcItem, byIdentifier: Map<String, DlcItem>): List<DlcItem> {
        val result = ArrayList<DlcItem>()
        if (item.getType() != DlcType.COLLECTION) return result
        for (identifier in item.getCollectionIncludeIdentifiers()) {
            val included = byIdentifier[identifier] ?: continue
            if (included === item || included.getType() == DlcType.COLLECTION) continue
            if (result.any { it.getId() == included.getId() }) continue
            result.add(included)
        }
        return result
    }

    private fun collectionStateStillPresent(item: DlcItem): Boolean {
        if (item.getType() != DlcType.COLLECTION) return false
        val state = DlcStateConfig.getState(item.getId()) ?: return false
        val targets = state.appliedTargets ?: return false
        return state.enabled && targets.isNotEmpty() && targets.all { raw ->
            val path = DlcPaths.parsePathLenient(raw) ?: return@all false
            val resolved = if (path.isAbsolute) path else DlcPaths.gameDir().resolve(path)
            resolved.normalize().exists()
        }
    }

    private fun isUnderInfoDir(path: Path, infoDir: Path?): Boolean {
        if (infoDir == null) {
            return false
        }
        return path.normalize().startsWith(infoDir.normalize())
    }

    private fun isUnderRequiredDir(path: Path, requiredDir: Path?): Boolean {
        if (requiredDir == null) {
            return false
        }
        return path.normalize().startsWith(requiredDir.normalize())
    }

    private fun isUnderUpdateDir(path: Path, updateDir: Path?): Boolean {
        if (updateDir == null) {
            return false
        }
        return path.normalize().startsWith(updateDir.normalize())
    }

    private fun isUnderRemoteDir(path: Path, remoteDir: Path?): Boolean {
        if (remoteDir == null) {
            return false
        }
        return path.normalize().startsWith(remoteDir.normalize())
    }

    private fun isUnderPresetDir(path: Path, presetDir: Path?): Boolean {
        if (presetDir == null) {
            return false
        }
        return path.normalize().startsWith(presetDir.normalize())
    }

    private fun findTooltip(
        relative: String,
        name: String,
        tooltips: Map<String, DlcTooltipLoader.TooltipData>,
        remoteMetadata: RemoteMetadataLookup,
    ): DlcTooltipLoader.TooltipData? = remoteMetadata.get(relative) ?: remoteMetadata.get(name) ?: tooltips[name]

    private fun addItem(
        grouped: MutableMap<DlcType?, MutableList<DlcItem?>?>,
        root: Path,
        source: Path,
        detectedType: DlcType,
        tooltips: Map<String, DlcTooltipLoader.TooltipData>,
        remoteMetadata: RemoteMetadataLookup,
        tooltipLoader: DlcTooltipLoader,
        infoDir: Path?,
        detectInstalledState: Boolean,
    ) {
        if (source.toAbsolutePath().normalize() in remoteMetadata.shadowed) return
        val relative = root.relativize(source).toString().replace('\\', '/').removePrefix("downloaded/DLCs/")
        val rootId = DlcPathUtil.toGameRelativePath(root).replace('\\', '/')
        val name = source.fileName.toString()
        val tooltipData = findTooltip(relative, name, tooltips, remoteMetadata)
        var fileNames = tooltipData?.fileNames ?: emptyList()
        if (fileNames.isNotEmpty() && fileNames.none { it == name }) {
            val merged = ArrayList(fileNames)
            merged.add(0, name)
            fileNames = merged
        }
        var effectiveType = detectedType
        var typeValid = false
        if (tooltipData != null) {
            typeValid = tooltipData.typeValid
            val tooltipType = tooltipData.type
            if (tooltipData.typeValid && tooltipType != null) {
                effectiveType = tooltipType
            }
        }
        if (detectedType == DlcType.TACZ_PACK && effectiveType != DlcType.TACZ_PACK) {
            effectiveType = detectedType
            typeValid = false
        }
        val id = effectiveType.name.lowercase() + ":" + rootId + "|" + relative
        var identifier = tooltipData?.identifier
        if (identifier.isNullOrBlank()) {
            identifier = name
        }
        val appliedTargetRaw = tooltipData?.appliedTargetRaw
        val configType = tooltipData != null && tooltipData.configType
        if (effectiveType == DlcType.UNKNOWN && appliedTargetRaw.isNullOrBlank()) {
            return
        }
        val enabled = isEnabledInState(id)
        val tips = tooltipData?.tips
        val hidden = tooltipData != null && tooltipData.hidden
        var displayNames = tooltipData?.displayName
        if (displayNames.isNullOrEmpty()) {
            displayNames = mapOf("en_us" to name)
        }
        val dependencies = tooltipData?.dependencies ?: emptyList()
        val conflicts = tooltipData?.conflicts ?: emptyList()
        val alarm = tooltipData != null && tooltipData.alarm
        val allowEnableByAll = tooltipData == null || tooltipData.allowEnableByAll
        val sources = ArrayList<Path>()
        if (fileNames.isNotEmpty() && effectiveType == DlcType.UNKNOWN) {
            for (entry in fileNames) {
                if (entry.isNullOrBlank()) {
                    continue
                }
                val resolved = root.resolve(entry.replace('\\', '/'))
                sources.add(resolved)
            }
        }
        val item = if (sources.isEmpty()) {
            DlcItem(id, identifier, name, effectiveType, source, appliedTargetRaw, enabled, tips, displayNames, dependencies, conflicts, allowEnableByAll, hidden, configType, alarm)
        } else {
            DlcItem(id, identifier, name, effectiveType, source, sources, appliedTargetRaw, enabled, tips, displayNames, dependencies, conflicts, allowEnableByAll, hidden, configType, alarm)
        }
        if (tooltipData != null) {
            item.setRedirectUrl(tooltipData.redirectUrl)
            item.setAlarmTips(tooltipData.alarmTips)
        }
        item.setDlcRoot(if (root in DlcConfig.getDlcRoots()) root else DlcConfig.getDlcRoot())
        item.setGroupDirectory(remoteMetadata.groupDirectories[relative])
        item.setMatchMode(tooltipData?.matchMode ?: "hash")
        if (detectInstalledState) {
            try {
                val installed = DlcItemFiles.installed(item)
                item.setEnabled(installed.isNotEmpty())
                item.getAppliedTargets().addAll(installed)
            } catch (_: IOException) { item.setEnabled(false) }
        }
        grouped[effectiveType]?.add(item)
    }

    private fun isEnabledInState(id: String): Boolean {
        val state = DlcStateConfig.getState(id)
        return state != null && state.enabled
    }

    private fun buildCollectionSources(root: Path, tooltips: Map<String, DlcTooltipLoader.TooltipData>?): Set<Path> {
        val sources = HashSet<Path>()
        if (tooltips == null) return sources
        for (data in tooltips.values) {
            if (data.type != DlcType.COLLECTION) continue
            val source = data.source
            if (source.isNullOrBlank()) continue
            val resolved = DlcCollectionSource.resolve(root, source)
            if (resolved != null) sources.add(resolved.normalize())
        }
        return sources
    }

    private fun buildGroupedOwners(tooltips: Map<String, DlcTooltipLoader.TooltipData>?): Map<String, String> {
        val owners = HashMap<String, String>()
        if (tooltips.isNullOrEmpty()) {
            return owners
        }
        for ((primary, data) in tooltips) {
            if (primary.isBlank()) {
                continue
            }
            if (data.type != DlcType.UNKNOWN) {
                continue
            }
            val fileNames = data.fileNames
            if (fileNames.isNullOrEmpty()) {
                continue
            }
            owners[primary] = primary
            for (name in fileNames) {
                if (name.isNullOrBlank()) {
                    continue
                }
                owners[name.replace('\\', '/')] = primary
            }
        }
        return owners
    }

    private fun classifyDirectory(dir: Path): DlcType? {
        val packMeta = dir.resolve("pack.mcmeta")
        val hasPack = packMeta.exists()
        val hasAssets = dir.resolve("assets").exists()
        val hasData = dir.resolve("data").exists()

        if (hasPack && (hasAssets || hasData)) {
            if (hasAssets && !hasData) {
                return DlcType.RESOURCE_PACK
            }
            if (hasData && !hasAssets) {
                return DlcType.DATA_PACK
            }
            return DlcType.RESOURCE_PACK
        }

        return null
    }

    private fun classifyZip(zipPath: Path): DlcType? {
        try {
            ZipFile(zipPath.toFile()).use { zipFile ->
                val hasPack = zipFile.getEntry("pack.mcmeta") != null
                val hasAssets = hasZipPrefix(zipFile, "assets/")
                val hasData = hasZipPrefix(zipFile, "data/")

                if (hasPack && (hasAssets || hasData)) {
                    if (hasAssets && !hasData) {
                        return DlcType.RESOURCE_PACK
                    }
                    if (hasData && !hasAssets) {
                        return DlcType.DATA_PACK
                    }
                    return DlcType.RESOURCE_PACK
                }
            }
        } catch (_: IOException) {
            return null
        }
        return null
    }

    private fun hasZipPrefix(zipFile: ZipFile, prefix: String): Boolean {
        return zipFile.stream().map(ZipEntry::getName).anyMatch { name -> name.startsWith(prefix) }
    }

    private fun buildRemoteMetadata(root: Path?): RemoteMetadataLookup {
        if (root == null || !root.isDirectory()) {
            return RemoteMetadataLookup.empty()
        }
        val entries = DlcRemoteLoader.load(root)
        if (entries.isEmpty()) {
            return RemoteMetadataLookup.empty()
        }
        val byFileName = HashMap<String, DlcTooltipLoader.TooltipData>()
        val lookup = RemoteMetadataLookup(byFileName)
        val ambiguousFileNames = HashSet<String>()
        for (entry: DlcRemoteEntry? in entries) {
            if (entry == null) {
                continue
            }
            val fileName = entry.fileNameHint
            if (fileName.isNullOrBlank()) {
                continue
            }
            val newPath = entry.resolveTargetPath(fileName)
            val legacy = if (entry.type == DlcType.DLC_PACK) root.resolve("pack").resolve(fileName) else entry.baseDir?.resolve(fileName)
            if (newPath != null && newPath.exists() && legacy != null) lookup.shadowed.add(legacy.toAbsolutePath().normalize())
            if (entry.type == DlcType.DLC_PACK) {
                if (newPath != null) lookup.shadowed.add(newPath.toAbsolutePath().normalize())
                if (legacy != null) lookup.shadowed.add(legacy.toAbsolutePath().normalize())
                continue
            }
            var identifier = entry.dlcIdentifier
            if (identifier.isNullOrBlank()) {
                identifier = fileName
            }
            val type = entry.type ?: DlcType.MOD
            val data = DlcTooltipLoader.TooltipData(
                identifier,
                entry.getTips(),
                entry.getDisplayNames(),
                type,
                true,
                true,
                entry.isConfigType,
                entry.isHidden,
                entry.isAllowEnableByAll,
                entry.getResolvedDependencyNames(),
                entry.getConflictNames(),
                entry.appliedTargetRaw,
                entry.redirectUrl,
                emptyList(),
                null,
                entry.isAlarm,
                entry.getAlarmTips(),
                matchMode = DlcFileMatch.mode(entry.matchMode),
            )
            if (legacy != null) {
                val relative = root.toAbsolutePath().normalize().relativize(legacy.toAbsolutePath().normalize()).toString().replace('\\', '/')
                lookup.byPath[relative] = data
                entry.configPath?.parent?.let { lookup.groupDirectories[relative] = it }
            }
            if (ambiguousFileNames.contains(fileName)) {
                continue
            }
            val existing = byFileName[fileName]
            if (existing == null) {
                byFileName[fileName] = data
            } else {
                byFileName.remove(fileName)
                ambiguousFileNames.add(fileName)
            }
        }
        return lookup
    }

    private class RemoteMetadataLookup(
        private val byFileName: Map<String, DlcTooltipLoader.TooltipData>,
    ) {
        companion object {
            @JvmStatic
            fun empty(): RemoteMetadataLookup {
                return RemoteMetadataLookup(emptyMap())
            }
        }

        val byPath = HashMap<String, DlcTooltipLoader.TooltipData>()
        val groupDirectories = HashMap<String, Path>()
        val shadowed = HashSet<Path>()
        fun get(fileName: String?): DlcTooltipLoader.TooltipData? {
            if (fileName.isNullOrBlank()) {
                return null
            }
            return byPath[fileName] ?: byFileName[fileName]
        }

        fun contains(fileName: String?): Boolean {
            return get(fileName) != null
        }
    }

}
