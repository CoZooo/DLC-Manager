package com.cozooo.dlc_manager.core

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.moveTo
import kotlin.io.path.useDirectoryEntries

object DlcResourceHistory {
    @JvmStatic fun key(config: String, identifier: String?): String = UUID.nameUUIDFromBytes((config + "\u0000" + identifier).toByteArray(StandardCharsets.UTF_8)).toString()

    @JvmStatic fun relativePath(path: Path): String = DlcPaths.gameDir().toAbsolutePath().normalize().relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/')

    private fun resolvePath(path: String): Path = DlcPaths.gameDir().toAbsolutePath().normalize().resolve(path).normalize()

    private fun read(root: Path, kind: String): DcObject {
        val file = root.resolve("tmp").resolve(kind).resolve("history.dc")
        val data = DlcDcConfigIO.read(file, DlcDcConfigIO.Layout.GENERIC) ?: run {
            if (file.exists()) throw IOException("Invalid resource history: $file")
            DcObject().apply {
                put("format", 1)
                put("resources", DcObject())
                put("backups", DcObject())
            }
        }
        if (data.getObject("resources") == null || data.getObject("backups") == null) throw IOException("Invalid resource history: $file")
        return data
    }

    private fun save(root: Path, kind: String, data: DcObject) {
        val file = root.resolve("tmp").resolve(kind).resolve("history.dc")
        com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(file)
        DlcDcFormatUtil.writeDocument(file, DcDocuments.fromObject(data))
    }

    @JvmStatic @Synchronized @Throws(IOException::class)
    fun downloaded(root: Path, key: String, identifier: String?, config: Path?, source: Path) {
        val data = read(root, "required")
        resource(data, root, key, identifier, config, source)
        save(root, "required", data)
    }

    private fun resource(data: DcObject, root: Path, key: String, identifier: String?, config: Path?, source: Path): DcObject {
        val resources = data.getObject("resources")!!
        val item = resources.getObject(key) ?: DcObject()
        if (item.has("active") && !item.get("active").asBoolean()) {
            item.put("targets", DcObject())
            item.put("status", "downloaded")
        }
        item.put("identifier", identifier)
        item.put("config", config?.let(::relativePath) ?: "")
        item.put("source", relativePath(source))
        item.put("downloaded", source.toAbsolutePath().normalize().startsWith(root.toAbsolutePath().normalize().resolve("downloaded/required")))
        val downloads = item.getArray("downloads") ?: DcArray()
        val downloadedPath = relativePath(source)
        if (item.get("downloaded").asBoolean() && downloads.none { it.asString() == downloadedPath }) downloads.add(downloadedPath)
        item.put("downloads", downloads)
        item.put("active", true)
        if (!item.has("targets")) item.put("targets", DcObject())
        if (!item.has("status")) item.put("status", "downloaded")
        resources.put(key, item)
        return item
    }

    @JvmStatic @Synchronized @Throws(IOException::class)
    fun prepare(root: Path, kind: String, key: String, identifier: String?, config: Path?, source: Path, target: Path, replace: Boolean) {
        prepare(root, kind, key, identifier, config, source, target, replace, "hash")
    }

    @JvmStatic @Throws(IOException::class)
    fun prepare(root: Path, kind: String, key: String, identifier: String?, config: Path?, source: Path, target: Path, replace: Boolean, mode: String?) {
        prepare(root, kind, key, identifier, config, source, source, target, replace, mode)
    }

    @JvmStatic @Synchronized @Throws(IOException::class)
    fun prepare(root: Path, kind: String, key: String, identifier: String?, config: Path?, source: Path, content: Path, target: Path, replace: Boolean, mode: String?) {
        if (replace) com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(target)
        val data = read(root, kind)
        val item = resource(data, root, key, identifier, config, source)
        val targets = item.getObject("targets")!!
        val targetKey = key(relativePath(target), "target")
        val previous = targets.getObject(targetKey)
        if (replace && target.exists()) {
            val directory = root.resolve("tmp").resolve(kind)
            val safeId = if (identifier.isNullOrBlank()) key else identifier.replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
            var timestamp = System.currentTimeMillis()
            var backup: Path
            do { backup = directory.resolve("$safeId.${timestamp++}") } while (backup.exists() || Path.of("$backup.old").exists())
            copy(target, backup)
            val record = DcObject().apply {
                put("resource", key)
                put("target", relativePath(target))
                put("path", root.toAbsolutePath().normalize().relativize(backup.toAbsolutePath().normalize()).toString().replace('\\', '/'))
                put("hash", DlcFileMatch.hash(backup))
                put("timestamp", timestamp - 1)
                put("old", false)
            }
            data.getObject("backups")!!.put(UUID.randomUUID().toString(), record)
        }
        val installed = DcObject().apply {
            put("path", relativePath(target))
            put("mode", DlcFileMatch.mode(mode))
            put("hash", DlcFileMatch.hash(if (!replace && target.exists()) target else content))
            put("owned", replace || kind == "dlc" || previous != null && previous.get("owned").asBoolean())
        }
        targets.put(targetKey, installed)
        item.put("status", if (replace) "installing" else "installed")
        save(root, kind, data)
    }

    @JvmStatic @Synchronized @Throws(IOException::class)
    fun installedPaths(root: Path, kind: String, key: String): List<Path> {
        val item = read(root, kind).getObject("resources")?.getObject(key) ?: return emptyList()
        if (!item.get("active").asBoolean()) return emptyList()
        return item.getObject("targets")!!.entrySet().map { resolvePath(it.value.asObject().getString("path")) }
    }

    @JvmStatic @Synchronized @Throws(IOException::class)
    fun complete(root: Path, kind: String, key: String) {
        val data = read(root, kind)
        val item = data.getObject("resources")?.getObject(key)
        if (item != null) {
            item.put("status", "installed")
            item.put("installedAt", System.currentTimeMillis())
            save(root, kind, data)
        }
    }

    @JvmStatic @Synchronized @Throws(IOException::class)
    fun rekey(root: Path, kind: String, oldKey: String, newKey: String) {
        if (oldKey == newKey) return
        val data = read(root, kind)
        val resources = data.getObject("resources")!!
        if (!resources.has(oldKey)) return
        val previous = resources.remove(oldKey).asObject()
        if (resources.has(newKey)) {
            val current = resources.getObject(newKey)!!
            if (previous.get("active").asBoolean()) {
                val targets = previous.getObject("targets")!!
                current.getObject("targets")!!.entrySet().forEach { targets.put(it.key, it.value) }
                current.put("targets", targets)
            }
        } else resources.put(newKey, previous)
        for (value in data.getObject("backups")!!.asMap().values) {
            val backup = value.asObject()
            if (oldKey == backup.getString("resource")) backup.put("resource", newKey)
        }
        save(root, kind, data)
    }

    @JvmStatic @Synchronized @Throws(IOException::class)
    fun restore(root: Path, kind: String, key: String, earliest: Boolean): Boolean {
        val data = read(root, kind)
        val resources = data.getObject("resources")!!
        if (!resources.has(key)) return false
        val item = resources.getObject(key)!!
        if (!item.get("active").asBoolean()) { archiveConsumed(root, kind, data); return true }
        val backups = data.getObject("backups")!!
        val replacements = LinkedHashMap<Path, Path>()
        val removals = ArrayList<Path>()
        for (value in item.getObject("targets")!!.asMap().values) {
            val installed = value.asObject()
            val targetPath = installed.getString("path")
            val target = resolvePath(targetPath)
            var selected: DcObject? = null
            for (backupValue in backups.asMap().values) {
                val backup = backupValue.asObject()
                if (backup.getString("resource") != key || backup.get("old").asBoolean() || backup.getString("target") != targetPath) continue
                val existing = selected
                if (existing == null || (if (earliest) backup.get("timestamp").asLong() < existing.get("timestamp").asLong() else backup.get("timestamp").asLong() > existing.get("timestamp").asLong())) selected = backup
            }
            val backupRecord = selected
            val mode = if (installed.has("mode")) installed.getString("mode") else "hash"
            val ownsTarget = installed.get("owned").asBoolean()
            val matching = target.exists() && (mode == "name" || installed.getString("hash") == DlcFileMatch.hash(target))
            if (ownsTarget && !matching && kind == "dlc" && mode == "hash") {
                DlcFileMatch.findByHash(installed.getString("hash"), target.parent)?.let { removals.add(it) }
            }
            if (backupRecord != null) {
                val backup = checkedBackup(root, kind, backupRecord.getString("path"))
                if (backupRecord.getString("hash") != DlcFileMatch.hash(backup)) throw IOException("Resource backup is damaged: $backup")
                replacements[target] = backup
            } else if (ownsTarget && matching) {
                removals.add(target)
            }
        }
        for (target in removals) {
            com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(target)
            delete(target)
        }
        for ((target, backup) in replacements) {
            com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(target)
            replace(backup, target)
        }
        deleteRecordedDirectories(item)
        for (backupValue in backups.asMap().values) {
            val backup = backupValue.asObject()
            if (backup.getString("resource") == key) backup.put("old", true)
        }
        item.put("active", false)
        item.put("status", "removed")
        save(root, kind, data)
        archiveConsumed(root, kind, data)
        return true
    }

    private fun archiveConsumed(root: Path, kind: String, data: DcObject) {
        var changed = false
        for (value in data.getObject("backups")!!.asMap().values) {
            val backup = value.asObject()
            val stored = backup.getString("path")
            if (!backup.get("old").asBoolean() || stored.endsWith(".old")) continue
            val path = checkedBackup(root, kind, stored)
            val old = path.resolveSibling("${path.fileName}.old")
            if (path.exists()) {
                com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(path)
                com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeWrite(old)
                move(path, old)
            }
            backup.put("path", root.toAbsolutePath().normalize().relativize(old).toString().replace('\\', '/'))
            changed = true
        }
        if (changed) save(root, kind, data)
    }

    @JvmStatic @Synchronized @Throws(IOException::class)
    fun reconcileRequired(root: Path, currentKeys: Set<String>) {
        reconcileRequired(root, currentKeys, emptySet())
    }

    @JvmStatic @Synchronized @Throws(IOException::class)
    fun reconcileRequired(root: Path, currentKeys: Set<String>, referencedDownloads: Set<String>) {
        val data = read(root, "required")
        archiveConsumed(root, "required", data)
        val removed = data.getObject("resources")!!.entrySet().filter { (key, value) ->
            val config = value.asObject().getString("config")
            key !in currentKeys && config.isNotBlank() && !resolvePath(config).exists()
        }.map { it.key }
        for (key in removed) {
            val item = data.getObject("resources")!!.getObject(key)!!
            restore(root, "required", key, true)
            for (stored in downloadedPaths(item)) {
                val source = resolvePath(stored)
                if (!source.startsWith(root.toAbsolutePath().normalize().resolve("downloaded/required"))) throw IOException("Invalid required resource cache: $source")
                val shared = stored in referencedDownloads || data.getObject("resources")!!.entrySet().any { (resourceKey, value) -> resourceKey in currentKeys && stored in downloadedPaths(value.asObject()) }
                if (!shared) delete(source)
            }
        }
    }

    private fun downloadedPaths(item: DcObject): Set<String> {
        val paths = HashSet<String>()
        if (item.has("downloads")) for (path in item.getArray("downloads")) paths.add(path.asString())
        if (item.get("downloaded").asBoolean()) paths.add(item.getString("source"))
        return paths
    }

    private fun checkedBackup(root: Path, kind: String, value: String): Path {
        val base = root.toAbsolutePath().normalize().resolve("tmp").resolve(kind)
        val path = root.toAbsolutePath().normalize().resolve(value).normalize()
        if (!path.startsWith(base)) throw IOException("Invalid resource backup path: $value")
        return path
    }

    private fun move(source: Path, target: Path) {
        target.toAbsolutePath().normalize().ensureParentDirectories()
        try { source.moveTo(target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
        catch (_: IOException) { source.moveTo(target, overwrite = true) }
    }

    @JvmStatic @Throws(IOException::class)
    fun replace(source: Path, target: Path) {
        val staging = target.resolveSibling("${target.fileName}.${UUID.randomUUID()}.partial")
        try {
            copy(source, staging)
            delete(target)
            move(staging, target)
        } finally { delete(staging) }
    }

    @JvmStatic @Throws(IOException::class)
    fun copy(source: Path, target: Path) {
        com.cozooo.dlc_manager.client.update.DlcUpdateJournal.beforeSyncWrite(target)
        if (source.isSymbolicLink()) throw IOException("Cannot copy symbolic link: $source")
        if (source.isDirectory()) {
            target.createDirectories()
            source.useDirectoryEntries { paths -> for (child in paths.toList()) copy(child, target.resolve(child.fileName)) }
        } else {
            target.ensureParentDirectories()
            source.copyTo(target, overwrite = true)
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun noteCreatedDirectories(root: Path, kind: String, key: String, directories: List<Path>?) {
        if (directories.isNullOrEmpty()) return
        val data = read(root, kind)
        val resources = data.getObject("resources")!!
        if (!resources.has(key)) return
        val item = resources.getObject(key)!!
        val gameRoot = DlcPaths.gameDir().toAbsolutePath().normalize()
        val created = item.getArray("createdDirs") ?: DcArray()
        val existing = HashSet<String>()
        for (value in created) existing.add(value.asString())
        var changed = false
        for (directory in directories) {
            val normalized = directory.toAbsolutePath().normalize()
            if (!normalized.startsWith(gameRoot) || normalized == gameRoot) continue
            val relative = relativePath(normalized)
            if (existing.add(relative)) {
                created.add(relative)
                changed = true
            }
        }
        if (!changed) return
        item.put("createdDirs", created)
        save(root, kind, data)
    }

    private fun deleteRecordedDirectories(item: DcObject?) {
        val createdDirs = item?.getArray("createdDirs") ?: return
        val gameRoot = DlcPaths.gameDir().toAbsolutePath().normalize()
        val directories = ArrayList<Path>()
        for (value in createdDirs) directories.add(resolvePath(value.asString()))
        directories.sortByDescending { it.nameCount }
        for (directory in directories) {
            if (!directory.startsWith(gameRoot) || directory == gameRoot) continue
            if (!directory.isDirectory() || directory.isSymbolicLink()) continue
            val empty = try {
                directory.useDirectoryEntries { !it.any() }
            } catch (exception: IOException) {
                continue
            }
            if (!empty) continue
            try {
                directory.deleteExisting()
            } catch (ignored: IOException) {
            }
        }
    }

    @JvmStatic @Throws(IOException::class)
    fun delete(path: Path) {
        if (!path.exists()) return
        if (path.isSymbolicLink()) throw IOException("Cannot delete symbolic link: $path")
        if (path.isDirectory()) path.useDirectoryEntries { paths -> for (child in paths.toList()) delete(child) }
        path.deleteExisting()
    }
}
