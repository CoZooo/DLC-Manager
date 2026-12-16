package com.cozooo.dlc_manager.core

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.client.core.DlcZipUtil
import com.cozooo.dlc_manager.client.download.DlcDownloadCandidate
import com.cozooo.dlc_manager.client.required.DlcRequiredEntry
import com.cozooo.dlc_manager.client.required.DlcRequiredService
import com.cozooo.dlc_manager.client.pack.DlcPackCFResolver
import com.cozooo.dlc_manager.client.pack.DlcPackInstallPlan
import com.cozooo.dlc_manager.client.pack.DlcPackManifest
import com.cozooo.dlc_manager.client.pack.DlcPackMetadata
import com.cozooo.dlc_manager.client.pack.DlcPackModrinthManifest
import com.cozooo.dlc_manager.client.pack.DlcPackPackage
import java.io.IOException
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Locale
import kotlin.io.path.createDirectories
import kotlin.io.path.fileSize
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.useDirectoryEntries
import kotlin.io.path.writeText

object DlcCollectionSource {
    private val GAME_ROOT_DIRECTORIES = setOf(
        "mods", "config", "kubejs", "resourcepacks", "shaderpacks", "datapacks",
        "defaultconfigs", "scripts", "openloader", "tacz", "saves", "worlds",
    )

    @JvmStatic
    fun resolve(dlcRoot: Path?, raw: String?): Path? {
        if (dlcRoot == null || raw.isNullOrBlank()) return null
        val parsed = try { Path.of(raw.replace('\\', '/').trim()) } catch (_: Exception) { return null }
        if (parsed.isAbsolute) return null
        val root = dlcRoot.toAbsolutePath().normalize()
        val resolved = root.resolve(parsed).normalize()
        return if (resolved.startsWith(root)) resolved else null
    }

    @JvmStatic
    @Throws(IOException::class)
    fun entries(source: Path?, dlcRoot: Path?, gameRoot: Path?, allowDownloads: Boolean): List<DlcPackInstallPlan.FileEntry> {
        return entries(source, dlcRoot, gameRoot, allowDownloads, null, emptyList())
    }

    @JvmStatic
    @Throws(IOException::class)
    fun entries(source: Path?, dlcRoot: Path?, gameRoot: Path?, allowDownloads: Boolean, collectionIdentifier: String?): List<DlcPackInstallPlan.FileEntry> {
        return entries(source, dlcRoot, gameRoot, allowDownloads, collectionIdentifier, emptyList())
    }

    @JvmStatic
    @Throws(IOException::class)
    fun entries(source: Path?, dlcRoot: Path?, gameRoot: Path?, allowDownloads: Boolean, collectionIdentifier: String?, remoteEntries: List<DcObject>?): List<DlcPackInstallPlan.FileEntry> {
        if (source == null || dlcRoot == null || gameRoot == null) return emptyList()
        val packageRoot = materialize(source, dlcRoot)
        val info = inspect(packageRoot, dlcRoot, source)
        val plan = DlcPackInstallPlan.build(info.pack, gameRoot, dlcRoot)
        if (info.pack.format == DlcPackPackage.Format.STANDARD && remoteEntries.isNullOrEmpty()) return meaningful(plan.files)
        val completion = completionEntries(info, dlcRoot, collectionIdentifier, remoteEntries)
        val cached = completion.mapNotNull { entry ->
            val name = entry.requiredFileName ?: entry.resolvedFileName ?: DlcRequiredService.resolveExistingFileName(entry) ?: return@mapNotNull null
            val path = entry.resolveRequiredPath(name) ?: return@mapNotNull null
            if (!path.isRegularFile()) return@mapNotNull null
            entry.resolveInstallationTargets(name).map { target -> DlcPackInstallPlan.FileEntry(path, DlcPathUtil.toGameRelativePath(target)) }
        }.flatten()
        return meaningful(DlcPackInstallPlan.merge(plan, if (allowDownloads) cached else emptyList()).files)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun completionEntries(source: Path?, dlcRoot: Path?, collectionIdentifier: String?): List<DlcRequiredEntry> {
        return completionEntries(source, dlcRoot, collectionIdentifier, emptyList())
    }

    @JvmStatic
    @Throws(IOException::class)
    fun completionEntries(source: Path?, dlcRoot: Path?, collectionIdentifier: String?, remoteEntries: List<DcObject>?): List<DlcRequiredEntry> {
        if (source == null || dlcRoot == null) return emptyList()
        val packageRoot = materialize(source, dlcRoot)
        val info = inspect(packageRoot, dlcRoot, source)
        return completionEntries(info, dlcRoot, collectionIdentifier, remoteEntries)
    }

    private fun completionEntries(info: CollectionInfo, dlcRoot: Path, collectionIdentifier: String?, remoteEntries: List<DcObject>?): List<DlcRequiredEntry> {
        val requiredDir = dlcRoot.resolve("required")
        val prefix = collectionIdentifier?.takeIf { it.isNotBlank() } ?: "collection"
        val result = ArrayList<DlcRequiredEntry>()
        when (info.pack.format) {
            DlcPackPackage.Format.CURSEFORGE -> {
                try {
                    for (requirement in DlcPackCFResolver.resolveManifestRequirements(info.pack)) {
                        val entry = DlcRequiredEntry(null, requiredDir)
                        entry.setIdentifier("$prefix:${requirement.relativePath}")
                        entry.requiredFileName = requirement.fileName
                        entry.curseforgeProjectId = requirement.projectId
                        entry.curseforgeFileId = requirement.fileId
                        entry.appliedTargetRaw = requirement.relativePath
                        result.add(entry)
                    }
                } catch (error: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("Collection file resolution was interrupted", error)
                }
            }
            DlcPackPackage.Format.MODRINTH -> {
                for (file in DlcPackModrinthManifest.resolveManifestRequirements(info.pack)) {
                    val entry = DlcRequiredEntry(null, requiredDir)
                    entry.setIdentifier("$prefix:${file.path}")
                    entry.requiredFileName = Path.of(file.path).fileName.toString()
                    entry.setDirectUrls(file.downloads)
                    entry.appliedTargetRaw = file.path
                    result.add(entry)
                }
            }
            DlcPackPackage.Format.STANDARD -> Unit
        }
        for (remote in remoteEntries.orEmpty()) {
            val identifier = stringValue(remote, "identifier") ?: continue
            val entry = DlcRequiredEntry(null, requiredDir)
            entry.setIdentifier("$prefix:remote:$identifier")
            entry.requiredFileName = stringValue(remote, "source")
            entry.modrinthProjectId = stringValue(remote, "modrinth_projectid")
            entry.modrinthVersionId = stringValue(remote, "modrinth_versionid")
            entry.curseforgeProjectId = stringValue(remote, "curseforge_projectid")
            entry.curseforgeFileId = stringValue(remote, "curseforge_fileid")
            entry.setDirectUrls(stringList(remote.get("directUrl")))
            entry.setDownloadPriority(DlcDownloadCandidate.readPriority(remote))
            entry.appliedTargetRaw = stringValue(remote, "target")
            result.add(entry)
        }
        return result
    }

    @JvmStatic
    @Throws(IOException::class)
    fun completionEntries(item: DlcItem?): List<DlcRequiredEntry> {
        if (item == null || item.getType() != DlcType.COLLECTION) return emptyList()
        return completionEntries(item, HashSet())
    }

    private fun completionEntries(item: DlcItem, visited: MutableSet<String>): List<DlcRequiredEntry> {
        val result = ArrayList<DlcRequiredEntry>()
        val id = item.getId()
        if (id != null && !visited.add(id)) return result
        val sources = item.getSourcePaths().ifEmpty { listOfNotNull(item.getSourcePath()) }
        for (source in sources) result.addAll(completionEntries(source, item.getDlcRoot(), item.getIdentifier(), item.getCollectionRemoteEntries()))
        for (included in item.getCollectionIncludedItems()) result.addAll(completionEntries(included, visited))
        if (id != null) visited.remove(id)
        return result
    }

    @JvmStatic
    @Throws(IOException::class)
    fun materialize(source: Path, dlcRoot: Path): Path {
        val normalized = source.toAbsolutePath().normalize()
        if (normalized.isDirectory()) return normalizeGameRoot(normalized)
        if (normalized.isRegularFile() && isManifestFile(normalized)) return normalized
        if (!normalized.isRegularFile() || !isArchive(normalized)) throw IOException("Collection source is not a directory, metadata file, or archive: $source")
        val cache = dlcRoot.toAbsolutePath().normalize().resolve("tmp/collection").resolve(cacheKey(normalized))
        val content = cache.resolve("content")
        val marker = cache.resolve("complete")
        if (!marker.isRegularFile()) {
            DlcZipUtil.deleteRecursive(content)
            content.createDirectories()
            DlcZipUtil.extractZip(normalized, content)
            marker.writeText("1")
        }
        return normalizeGameRoot(content)
    }

    private fun inspect(root: Path, dlcRoot: Path, source: Path): CollectionInfo {
        if (source.isRegularFile() && isManifestFile(source)) return inspectMetadata(source, dlcRoot)
        val normalized = normalizeGameRoot(root)
        val cacheRoot = dlcRoot.toAbsolutePath().normalize().resolve("tmp/collection").resolve(if (source.isRegularFile()) cacheKey(source) else "dir-" + cacheKeyForDirectory(source))
        val index = normalized.resolve("modrinth.index.json")
        if (index.isRegularFile()) {
            val pack = DlcPackPackage(normalized, DlcPackPackage.Format.MODRINTH, normalized, normalized.resolve("overrides"), normalized, index, null, index, emptyList(), syntheticMetadata(), DlcPackModrinthManifest.read(index))
            return CollectionInfo(pack, cacheRoot)
        }
        val manifest = normalized.resolve("manifest.json")
        if (manifest.isRegularFile()) {
            val pack = DlcPackPackage(normalized, DlcPackPackage.Format.CURSEFORGE, normalized, normalized.resolve("overrides"), normalized, manifest, null, manifest, DlcPackManifest.read(manifest).files, syntheticMetadata())
            return CollectionInfo(pack, cacheRoot)
        }
        val pack = DlcPackPackage(normalized, DlcPackPackage.Format.STANDARD, normalized, normalized, normalized, normalized, null, null, emptyList(), syntheticMetadata())
        return CollectionInfo(pack, cacheRoot)
    }

    private fun inspectMetadata(source: Path, dlcRoot: Path): CollectionInfo {
        val parent = source.parent ?: dlcRoot
        val emptyRoot = dlcRoot.resolve("tmp/collection").resolve("standalone-empty").resolve(cacheKey(source))
        val name = source.fileName.toString().lowercase(Locale.ROOT)
        if (name == "modrinth.index.json") {
            val pack = DlcPackPackage(parent, DlcPackPackage.Format.MODRINTH, emptyRoot, emptyRoot, parent, source, null, source, emptyList(), syntheticMetadata(), DlcPackModrinthManifest.read(source))
            return CollectionInfo(pack, dlcRoot.resolve("tmp/collection").resolve(cacheKey(source)))
        }
        val pack = DlcPackPackage(parent, DlcPackPackage.Format.CURSEFORGE, emptyRoot, emptyRoot, parent, source, null, source, DlcPackManifest.read(source).files, syntheticMetadata())
        return CollectionInfo(pack, dlcRoot.resolve("tmp/collection").resolve(cacheKey(source)))
    }

    private fun normalizeGameRoot(root: Path): Path {
        val children = try { root.useDirectoryEntries { entries -> entries.filter { !isJunkName(it.name) }.toList() } } catch (_: IOException) { return root }
        val directories = children.filter { it.isDirectory() }
        if (children.none { it.isRegularFile() } && directories.size == 1) {
            val candidate = directories[0]
            if (candidate.resolve("manifest.json").isRegularFile() || candidate.resolve("modrinth.index.json").isRegularFile()) {
                return candidate
            }
            val recognized = try {
                candidate.useDirectoryEntries { entries -> entries.filter { it.isDirectory() }.map { it.name.lowercase(Locale.ROOT) }.filter(GAME_ROOT_DIRECTORIES::contains).distinct().count() }
            } catch (_: IOException) { 0 }
            val namedGameRoot = GAME_ROOT_DIRECTORIES.contains(candidate.fileName.toString().lowercase(Locale.ROOT))
            if (!namedGameRoot && recognized >= 1) return candidate
            if (recognized >= 2) return candidate
        }
        return root
    }

    private fun meaningful(files: List<DlcPackInstallPlan.FileEntry>): List<DlcPackInstallPlan.FileEntry> {
        return files.filter { !isJunkRelative(it.relativePath) }
    }

    private fun isJunkRelative(relative: String?): Boolean {
        if (relative == null) return true
        return relative.split("/").any { isJunkName(it) }
    }

    private fun isJunkName(name: String): Boolean {
        return name == "__MACOSX" || name == ".DS_Store"
    }

    private fun isArchive(path: Path): Boolean {
        val name = path.fileName?.toString()?.lowercase(Locale.ROOT) ?: return false
        return name.endsWith(".zip") || name.endsWith(".mrpack")
    }

    private fun isManifestFile(path: Path): Boolean {
        val name = path.fileName?.toString()?.lowercase(Locale.ROOT) ?: return false
        return name == "manifest.json" || name == "modrinth.index.json"
    }

    private fun stringValue(obj: DcObject, key: String): String? {
        val value = obj.get(key)
        return if (value != null && value.isScalar) value.asString().trim().takeIf { it.isNotBlank() } else null
    }

    private fun stringList(element: DcValue?): List<String> {
        if (element == null || element.isNull) return emptyList()
        if (element.isScalar) return listOfNotNull(element.asString().trim().takeIf { it.isNotBlank() })
        if (element !is DcArray) return emptyList()
        return element.mapNotNull { value -> if (value.isScalar) value.asString().trim().takeIf { it.isNotBlank() } else null }
    }

    private fun cacheKey(path: Path): String {
        val value = path.toString() + "\u0000" + path.getLastModifiedTime().toMillis() + "\u0000" + path.fileSize()
        return MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun cacheKeyForDirectory(path: Path): String = MessageDigest.getInstance("SHA-256").digest(path.toAbsolutePath().normalize().toString().toByteArray()).joinToString("") { "%02x".format(it) }

    private fun syntheticMetadata() = DlcPackMetadata("collection", "0", "universal", "", "", listOf("Unknown Author"), emptyList(), false, emptyList(), emptyList(), emptyMap(), emptyMap(), emptyMap(), emptyList(), emptyList())
    private class CollectionInfo(val pack: DlcPackPackage, val cacheRoot: Path)
}
