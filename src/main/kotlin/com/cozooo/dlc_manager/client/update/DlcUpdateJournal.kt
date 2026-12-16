package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcPaths
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.PathWalkOption
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.name
import kotlin.io.path.useDirectoryEntries
import kotlin.io.path.walk

class DlcUpdateJournal private constructor(game: Path, directory: Path, private val entries: DcArray, private val roots: List<Path>) : AutoCloseable {
    private val game = game.toAbsolutePath().normalize()
    private val directory = directory.toAbsolutePath().normalize()

    fun capture(target: Path) {
        var normalized = target.toAbsolutePath().normalize()
        val internal = directory.parent.parent
        if (normalized.startsWith(internal)) return
        if (internal.startsWith(normalized)) throw IOException("Update target contains pending task: $target")
        while (!normalized.exists(LinkOption.NOFOLLOW_LINKS) && normalized.parent != null && normalized.parent != game &&
            !normalized.parent.exists(LinkOption.NOFOLLOW_LINKS)) normalized = normalized.parent
        if (!allowed(normalized)) throw IOException("Invalid pending update target: $target")
        checkLinks(normalized)
        for (value in entries) if (normalized.startsWith(resolve(value.asObject().getString("path")!!))) return
        val relative = relativePath(game, normalized)
        val trusted = DcArray()
        roots.forEach { trusted.add(relativePath(game, it)) }
        val name = entries.size().toString()
        val exists = normalized.exists(LinkOption.NOFOLLOW_LINKS)
        if (exists) copy(normalized, directory.resolve("backups").resolve(name))
        val entry = DcObject()
        entry.put("path", relative)
        entry.put("backup", name)
        entry.put("existed", exists)
        entries.add(entry)
        val root = DcObject()
        root.put("entries", entries)
        root.put("roots", trusted)
        DlcDcFormatUtil.writeDocument(directory.resolve("recovery.dc"), DcDocuments.fromObject(root))
    }

    fun rollback() {
        ACTIVE.remove()
        var failure: IOException? = null
        for (index in entries.size() - 1 downTo 0) {
            val entry = entries[index].asObject()
            try {
                val target = resolve(entry.getString("path") ?: throw IOException("Invalid recovery path"))
                val backup = directory.resolve("backups").resolve(entry.getString("backup") ?: throw IOException("Invalid recovery backup")).normalize()
                if (!backup.startsWith(directory.resolve("backups"))) throw IOException("Invalid recovery backup")
                val existed = readBoolean(entry, "existed")
                if (existed && !backup.exists()) throw IOException("Missing recovery backup: $backup")
                remove(target)
                if (existed) copy(backup, target)
            } catch (exception: IOException) {
                if (failure == null) failure = exception else failure.addSuppressed(exception)
            }
        }
        failure?.let { throw it }
    }

    private fun allowed(path: Path): Boolean = path != game && (path.startsWith(game) ||
        roots.any { path.startsWith(it.toAbsolutePath().normalize()) })

    private fun resolve(relative: String): Path {
        val target = resolveRelativePath(game, relative)
        if (!allowed(target) || target.startsWith(directory)) throw IOException("Invalid recovery path")
        checkLinks(target)
        return target
    }

    private fun checkLinks(target: Path) {
        var part: Path? = target
        while (part != null && (part == game || allowed(part))) {
            if (part.isSymbolicLink()) throw IOException("Cannot update symbolic link: $target")
            part = part.parent
        }
    }

    override fun close() {
        SYNC.remove()
        ACTIVE.remove()
        com.cozooo.dlc_manager.client.helper.DlcFileOpsHelperClient.requireImmediateOperations(false)
    }

    companion object {
        private val ACTIVE = ThreadLocal<DlcUpdateJournal>()
        private val SYNC = ThreadLocal<Boolean>()

        @JvmStatic @Throws(IOException::class)
        fun openSync(game: Path, directory: Path): DlcUpdateJournal = open(game, directory).also { SYNC.set(true) }

        @JvmStatic fun beforeSyncWrite(target: Path?) { if (SYNC.get() == true) beforeWrite(target) }

        @JvmStatic
        fun open(game: Path, directory: Path): DlcUpdateJournal {
            SYNC.remove()
            val log = directory.resolve("recovery.dc")
            val saved = if (log.exists()) DcDocuments.read(log).toObject() else DcObject()
            val entries = if (saved.has("entries")) saved.getArray("entries") else DcArray()
            val roots = if (saved.has("roots")) (saved.getArray("roots") ?: throw IOException("Invalid pending update recovery journal")).map { resolveRelativePath(game, it.asString()) }
                else com.cozooo.dlc_manager.core.DlcConfig.getDlcRoots()
            if (entries == null) throw IOException("Invalid pending update recovery journal")
            return DlcUpdateJournal(game, directory, entries, roots.toList()).also {
                ACTIVE.set(it)
                com.cozooo.dlc_manager.client.helper.DlcFileOpsHelperClient.requireImmediateOperations(true)
            }
        }

        @JvmStatic
        fun relativePath(base: Path, path: Path): String = try {
            base.toAbsolutePath().normalize().relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/')
        } catch (exception: IllegalArgumentException) {
            throw IOException("Cannot store a relative path across filesystem roots", exception)
        }

        @JvmStatic
        fun resolveRelativePath(base: Path, value: String): Path {
            val relative = DlcPaths.parsePathLenient(value) ?: throw IOException("Expected a relative path")
            if (relative.isAbsolute || value.startsWith("\\") || value.matches(Regex("^[A-Za-z]:.*"))) throw IOException("Expected a relative path")
            return base.toAbsolutePath().normalize().resolve(relative).normalize()
        }

        @JvmStatic
        fun isActive(): Boolean = ACTIVE.get() != null

        @JvmStatic
        fun beforeOperation(target: Path?) {
            val journal = ACTIVE.get() ?: return
            if (target == null) return
            val path = target.toAbsolutePath().normalize()
            val internal = journal.directory.parent.parent
            val runtime = journal.game.resolve(".dlc-manager")
            check(journal.allowed(path) && !path.startsWith(internal) && !internal.startsWith(path) && !path.startsWith(runtime) && !runtime.startsWith(path)) {
                "Invalid pending update operation target: $target"
            }
        }

        @JvmStatic
        fun beforeWriteCanonical(target: Path) {
            val journal = ACTIVE.get() ?: return
            for (anchor in journal.roots + listOf(journal.game)) {
                val original = anchor.toAbsolutePath().normalize()
                var ancestor = original
                while (!ancestor.exists(LinkOption.NOFOLLOW_LINKS)) ancestor = ancestor.parent
                val canonical = ancestor.toRealPath().resolve(ancestor.relativize(original))
                if (target.startsWith(canonical)) {
                    journal.capture(original.resolve(canonical.relativize(target)))
                    return
                }
            }
            throw IOException("Invalid pending update target: $target")
        }

        @JvmStatic
        fun beforeWrite(target: Path?) {
            val journal = ACTIVE.get() ?: return
            if (target == null) return
            try { journal.capture(target) }
            catch (exception: IOException) { throw IllegalStateException("Cannot back up pending update target: $target", exception) }
        }

        private fun readBoolean(obj: DcObject?, key: String): Boolean = when (val value = obj?.get(key)) {
            is DcBoolean -> value.value()
            is DcString -> value.value().toBoolean()
            else -> false
        }

        private fun copy(source: Path, target: Path) {
            if (source.isSymbolicLink()) throw IOException("Cannot back up symbolic link: $source")
            if (!source.isDirectory(LinkOption.NOFOLLOW_LINKS)) {
                target.parent?.createDirectories()
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
                return
            }
            target.createDirectories()
            source.useDirectoryEntries { stream -> for (child in stream.toList()) copy(child, target.resolve(child.name)) }
        }

        @OptIn(ExperimentalPathApi::class)
        private fun remove(target: Path) {
            if (!target.exists(LinkOption.NOFOLLOW_LINKS)) return
            if (target.isSymbolicLink()) throw IOException("Cannot restore symbolic link: $target")
            target.walk(PathWalkOption.INCLUDE_DIRECTORIES).sortedDescending().forEach { it.deleteExisting() }
        }
    }
}
