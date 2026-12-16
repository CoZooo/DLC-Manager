package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcNumber
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.*
import java.util.UUID
import kotlin.io.path.*

@OptIn(ExperimentalPathApi::class)
object DlcUpdateWorldBackup {
    data class World(val name: String, val modified: Long) {
        fun name(): String = name
        fun modified(): Long = modified
    }
    data class Snapshot(val id: String, val kind: String, val timestamp: Long, val worlds: List<String>) {
        fun id(): String = id
        fun kind(): String = kind
        fun timestamp(): Long = timestamp
        fun worlds(): List<String> = worlds
    }

    @JvmStatic fun listWorlds(rawGame: Path): List<World> {
        val game = canonical(rawGame)
        val saves = game.resolve("saves")
        if (!saves.exists()) return emptyList()
        safe(saves)
        return saves.useDirectoryEntries { paths ->
            paths.mapNotNull { path ->
                if (!path.isDirectory(LinkOption.NOFOLLOW_LINKS) || path.isSymbolicLink()) return@mapNotNull null
                val level = path.resolve("level.dat")
                if (!level.isRegularFile(LinkOption.NOFOLLOW_LINKS)) return@mapNotNull null
                World(path.name, level.getLastModifiedTime().toMillis())
            }.sortedWith(compareByDescending<World> { it.modified }.thenBy { it.name }).toList()
        }
    }

    @JvmStatic fun list(rawRoot: Path): List<Snapshot> {
        val sets = canonical(rawRoot).resolve("worlds/sets")
        if (!sets.exists()) return emptyList()
        safe(sets)
        return sets.useDirectoryEntries { paths ->
            paths.filter { it.name.endsWith(".dc") }.mapNotNull { file ->
                safe(file)
                val data = DcDocuments.read(file).toObject()
                val names = (data.getArray("worlds") ?: DcArray()).map { validName(it.asObject().getString("name").orEmpty()) }
                if (names.isEmpty()) return@mapNotNull null
                Snapshot(data.getString("id").orEmpty(), data.getString("kind").orEmpty(), readLong(data, "timestamp"), names)
            }.sortedWith(compareByDescending<Snapshot> { it.timestamp }.thenBy { it.id }).toList()
        }
    }

    @JvmStatic fun pointer(rawRoot: Path, kind: String): String? {
        val root = canonical(rawRoot)
        val file = root.resolve("worlds/$kind.dc")
        if (!file.exists()) return null
        safe(file)
        val id = validName(DcDocuments.read(file).toObject().getString("id").orEmpty())
        return id.takeIf { available(root, it) }
    }

    @JvmStatic fun worldNames(root: Path, id: String): List<String> = (read(canonical(root), id)
        .getArray("worlds") ?: DcArray()).map { validName(it.asObject().getString("name").orEmpty()) }

    @JvmStatic fun point(rawRoot: Path, kind: String, id: String) {
        val root = canonical(rawRoot)
        val data = DcObject()
        data.put("id", validName(id))
        val file = root.resolve("worlds/$kind.dc")
        safe(file)
        DlcUpdateJournal.beforeWriteCanonical(file)
        write(file, data)
    }

    @JvmStatic fun capture(rawGame: Path, rawRoot: Path, names: Collection<String>, kind: String): String {
        val game = canonical(rawGame)
        val root = canonical(rawRoot)
        val id = UUID.randomUUID().toString()
        val directory = root.resolve("worlds/data/$id")
        safe(directory)
        val data = DcObject()
        data.put("id", id)
        data.put("kind", kind)
        data.put("timestamp", System.currentTimeMillis())
        val worlds = DcArray()
        for (raw in names.toSet()) {
            val name = validName(raw)
            val source = game.resolve("saves").resolve(name)
            safe(source)
            if (directory.startsWith(source) || source.startsWith(directory)) throw IOException("World backup overlaps source world: $name")
            val exists = source.exists()
            val entry = DcObject()
            entry.put("name", name)
            entry.put("exists", exists)
            if (exists) lock(source).use { copy(source, directory.resolve(name)) }
            worlds.add(entry)
        }
        data.put("worlds", worlds)
        val manifest = root.resolve("worlds/sets/$id.dc")
        safe(manifest)
        write(manifest, data)
        return id
    }

    @JvmStatic fun restore(rawGame: Path, rawRoot: Path, id: String, selection: Collection<String>?) {
        val game = canonical(rawGame)
        val root = canonical(rawRoot)
        restoreWithRecovery(game, root, id, selection, "recovery")
    }

    private fun restoreWithRecovery(game: Path, root: Path, id: String, selection: Collection<String>?, kind: String): String? {
        val data = read(root, id)
        val names = (data.getArray("worlds") ?: DcArray()).map { validName(it.asObject().getString("name").orEmpty()) }
            .filter { selection == null || selection.contains(it) }
        if (names.isEmpty()) return null
        val recovery = capture(game, root, names, kind)
        if (kind == "rollback") point(root, "after", recovery)
        try {
            restoreRaw(game, root, id, names)
            if (kind != "return") {
                val targets = returnTargets(root)
                names.forEach { targets[it] = recovery }
                saveReturns(root, targets)
            }
        }
        catch (failure: Exception) {
            try { restoreRaw(game, root, recovery, names) }
            catch (recoveryFailure: Exception) { failure.addSuppressed(recoveryFailure) }
            throw failure
        }
        return recovery
    }

    @JvmStatic fun rollback(rawGame: Path, rawRoot: Path) {
        val game = canonical(rawGame)
        val root = canonical(rawRoot)
        val before = pointer(root, "before") ?: return
        restoreWithRecovery(game, root, before, null, "rollback")
    }

    @JvmStatic fun returnTargets(rawRoot: Path): MutableMap<String, String> {
        val root = canonical(rawRoot)
        val file = root.resolve("worlds/returns.dc")
        safe(file)
        val result = linkedMapOf<String, String>()
        if (!file.exists()) return result
        val data = DcDocuments.read(file).toObject()
        if (!data.has("worlds")) return result
        val namesBySnapshot = mutableMapOf<String, Set<String>>()
        for ((rawName, value) in (data.getObject("worlds") ?: DcObject()).entrySet()) {
            val name = validName(rawName)
            val id = validName(value.asString())
            val names = namesBySnapshot.getOrPut(id) {
                if (available(root, id)) worldNames(root, id).toSet() else emptySet()
            }
            if (name in names) result[name] = id
        }
        return result
    }

    @JvmStatic fun returnBeforeRestore(rawGame: Path, rawRoot: Path, name: String) {
        val root = canonical(rawRoot)
        val game = canonical(rawGame)
        validName(name)
        val targets = returnTargets(root)
        val id = targets[name] ?: throw IOException("No state before world rollback: $name")
        val temporary = restoreWithRecovery(game, root, id, listOf(name), "return")
        targets.remove(name)
        saveReturns(root, targets)
        if (read(root, id).getString("kind") != "update") delete(root, id, listOf(name))
        if (temporary != null) delete(root, temporary, null)
    }

    @JvmStatic fun delete(rawRoot: Path, id: String, selection: Collection<String>?) {
        val root = canonical(rawRoot)
        val data = read(root, id)
        val remaining = DcArray()
        val removed = mutableListOf<String>()
        for (value in data.getArray("worlds") ?: DcArray()) {
            val name = validName(value.asObject().getString("name").orEmpty())
            if (selection == null || selection.contains(name)) removed.add(name) else remaining.add(value.deepCopy())
        }
        if (removed.isEmpty() && selection != null) return
        val manifest = root.resolve("worlds/sets/${validName(id)}.dc")
        val directory = root.resolve("worlds/data/$id")
        val trash = root.resolve("worlds/trash/${UUID.randomUUID()}")
        safe(trash)
        removed.forEach { checkTree(directory.resolve(it)) }
        val moved = mutableListOf<String>()
        try {
            trash.createDirectories()
            for (name in removed) {
                val source = directory.resolve(name)
                if (source.exists()) {
                    source.moveTo(trash.resolve(name))
                    moved.add(name)
                }
            }
            if (remaining.isEmpty) manifest.moveTo(trash.resolve("meta.dc"))
            else {
                data.put("worlds", remaining)
                write(manifest, data)
            }
        } catch (failure: Exception) {
            for (name in moved) {
                try { trash.resolve(name).moveTo(directory.resolve(name)) }
                catch (restoreFailure: Exception) { failure.addSuppressed(restoreFailure) }
            }
            throw failure
        }
        if (remaining.isEmpty) {
            for (kind in listOf("before", "after")) {
                val file = root.resolve("worlds/$kind.dc")
                safe(file)
                if (file.exists() && id == DcDocuments.read(file).toObject().getString("id")) file.deleteExisting()
            }
        }
        saveReturns(root, returnTargets(root))
        removeTree(trash)
        if (directory.isDirectory() && directory.useDirectoryEntries { it.none() }) directory.deleteExisting()
    }

    @JvmStatic fun deleteAll(root: Path) {
        removeTree(canonical(root).resolve("worlds"))
    }

    private fun saveReturns(root: Path, targets: Map<String, String>) {
        val worlds = DcObject()
        for ((name, id) in targets) worlds.put(validName(name), validName(id))
        val data = DcObject()
        data.put("worlds", worlds)
        val file = root.resolve("worlds/returns.dc")
        safe(file)
        DlcUpdateJournal.beforeWriteCanonical(file)
        write(file, data)
    }

    private fun available(root: Path, id: String): Boolean {
        val file = root.resolve("worlds/sets/${validName(id)}.dc")
        safe(file)
        return file.isRegularFile(LinkOption.NOFOLLOW_LINKS)
    }

    private fun checkTree(path: Path) {
        safe(path)
        if (!path.exists()) return
        path.visitFileTree {
            onPreVisitDirectory { dir, _ ->
                safe(dir)
                FileVisitResult.CONTINUE
            }
            onVisitFile { file, _ ->
                safe(file)
                FileVisitResult.CONTINUE
            }
        }
    }

    private fun removeTree(path: Path) {
        checkTree(path)
        deleteContents(path, preserveWorld = false)
    }

    private fun write(file: Path, data: DcObject) {
        file.parent.createDirectories()
        val document = if (file.exists()) DcDocuments.read(file) else DcDocuments.create()
        val current = document.root()
        for ((key, value) in data.entrySet()) current.put(key, value.deepCopy())
        DlcDcFormatUtil.writeDocument(file, document)
    }

    private fun read(root: Path, id: String): DcObject {
        val file = root.resolve("worlds/sets/${validName(id)}.dc")
        safe(file)
        val data = DcDocuments.read(file).toObject()
        if (id != data.getString("id")) throw IOException("Invalid world backup")
        return data
    }

    private fun restoreRaw(game: Path, root: Path, id: String, names: Collection<String>) {
        val data = read(root, id)
        for (value in data.getArray("worlds") ?: DcArray()) {
            val entry = value.asObject()
            val name = validName(entry.getString("name").orEmpty())
            if (!names.contains(name)) continue
            val target = game.resolve("saves").resolve(name)
            val source = root.resolve("worlds/data/${validName(id)}").resolve(name)
            safe(target)
            safe(source)
            val exists = readBoolean(entry, "exists")
            if (exists && !source.isDirectory(LinkOption.NOFOLLOW_LINKS)) throw IOException("Missing world backup: $name")
            DlcUpdateJournal.beforeWriteCanonical(target)
            lock(target).use {
                deleteContents(target, preserveWorld = true)
                if (exists) copy(source, target)
            }
            if (!exists && target.exists()) {
                target.resolve("session.lock").deleteIfExists()
                target.deleteExisting()
            }
        }
    }

    private fun validName(name: String): String {
        if (name.isBlank() || name == "." || name == ".." || name.contains('/') || name.contains('\\') || Path.of(name).isAbsolute) {
            throw IOException("Invalid world backup name")
        }
        return name
    }

    private fun canonical(path: Path): Path {
        val absolute = path.toAbsolutePath().normalize()
        var ancestor = absolute
        while (!ancestor.exists(LinkOption.NOFOLLOW_LINKS)) ancestor = ancestor.parent
        return ancestor.toRealPath().resolve(ancestor.relativize(absolute))
    }

    private fun safe(path: Path) {
        var part: Path? = path.toAbsolutePath().normalize()
        while (part != null) {
            if (part.isSymbolicLink()) throw IOException("World backups do not support symbolic links: $part")
            part = part.parent
        }
    }

    private fun copy(source: Path, target: Path) {
        val sessionLock = source.resolve("session.lock")
        source.visitFileTree {
            onPreVisitDirectory { dir, _ ->
                safe(dir)
                target.resolve(source.relativize(dir)).createDirectories()
                FileVisitResult.CONTINUE
            }
            onVisitFile { file, attrs ->
                if (file != sessionLock) {
                    safe(file)
                    if (!attrs.isRegularFile) throw IOException("Unsupported world file: $file")
                    file.copyTo(target.resolve(source.relativize(file)), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
                }
                FileVisitResult.CONTINUE
            }
        }
    }

    private fun deleteContents(target: Path, preserveWorld: Boolean) {
        if (!target.exists()) return
        val sessionLock = if (preserveWorld) target.resolve("session.lock") else null
        target.visitFileTree {
            onVisitFile { file, _ ->
                safe(file)
                if (file != sessionLock) file.deleteExisting()
                FileVisitResult.CONTINUE
            }
            onPostVisitDirectory { dir, error ->
                if (error != null) throw error
                if (!preserveWorld || dir != target) dir.deleteExisting()
                FileVisitResult.CONTINUE
            }
        }
    }

    private fun lock(world: Path): WorldLock {
        val file = world.resolve("session.lock")
        safe(file)
        if (!file.exists()) return WorldLock(null, null)
        val channel = FileChannel.open(file, StandardOpenOption.WRITE)
        try {
            val lock = channel.tryLock() ?: throw IOException("World is open. Leave the world before backing up or restoring: ${world.fileName}")
            return WorldLock(channel, lock)
        } catch (failure: Exception) {
            channel.close()
            throw IOException("World is open or locked: ${world.fileName}", failure)
        }
    }

    private fun readLong(obj: DcObject?, key: String): Long = when (val value = obj?.get(key)) {
        is DcNumber -> value.asLong()
        is DcString -> value.value().trim().toLong()
        else -> throw IllegalStateException("Missing or invalid long field: $key")
    }

    private fun readBoolean(obj: DcObject?, key: String): Boolean = when (val value = obj?.get(key)) {
        is DcBoolean -> value.value()
        is DcString -> value.value().toBoolean()
        else -> false
    }

    private class WorldLock(val channel: FileChannel?, val lock: FileLock?) : AutoCloseable {
        override fun close() {
            try { lock?.release() }
            finally { channel?.close() }
        }
    }
}
