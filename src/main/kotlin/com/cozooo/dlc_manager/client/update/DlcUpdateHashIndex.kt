package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcDocument
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcFileMatch
import com.cozooo.dlc_manager.core.DlcPathUtil
import java.io.IOException
import java.nio.file.FileVisitResult.CONTINUE
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.concurrent.locks.ReentrantLock
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.visitFileTree

class DlcUpdateHashIndex private constructor(hashes: Map<String, String>) {
    private val namesByHash by lazy {
        hashes.entries.groupBy({ it.value.lowercase() }, { it.key })
    }

    fun findDeleteMatches(gameDir: Path, raw: String, expectedHash: String?): List<Path> {
        val named = DlcPathUtil.findMatches(gameDir, raw)
        if (named.isNotEmpty()) return named
        val pattern = DlcPathUtil.normalizePattern(raw)?.takeIf { it.startsWith("mods/") } ?: return emptyList()
        val expected = expectedHash?.trim()?.lowercase()?.takeIf(sha256::matches) ?: return emptyList()
        val parentPattern = pattern.substringBeforeLast('/')
        val mods = gameDir.modsDirectory()
        return namesByHash[expected].orEmpty().mapNotNull { name ->
            if (!DlcPathUtil.matches(parentPattern, "mods/$name".substringBeforeLast('/'))) return@mapNotNull null
            mods.resolve(name).normalize().takeIf { isSafeFile(mods, it) }
        }.sorted()
    }

    companion object {
        private val sha256 = Regex("[0-9a-f]{64}")
        private val indexLock = ReentrantLock(true)

        @JvmStatic
        @Throws(IOException::class)
        fun prepare(gameDir: Path, dlcRoot: Path): DlcUpdateHashIndex = withIndexLock {
            val path = dlcRoot.indexPath()
            val document = if (path.exists()) DcDocuments.read(path) else DcDocuments.create()
            var dirty = !document.root().has("files")
            val files = document.files()
            val mods = gameDir.modsDirectory()
            val current = buildMap {
                for (file in mods.regularFiles()) {
                    if (!isSafeFile(mods, file)) continue
                    val name = mods.relativize(file).toString().replace('\\', '/')
                    val cached = files.getDcString(name)?.value()
                    val hash = cached?.takeIf(String::isNotBlank) ?: DlcFileMatch.hashOutsideScan(file).also {
                        files.put(name, it)
                        dirty = true
                    }
                    put(name, hash)
                }
            }
            if (files.keySet().retainAll(current.keys)) dirty = true
            if (dirty) DlcDcFormatUtil.writeDocument(path, document)
            DlcUpdateHashIndex(current)
        }

        @JvmStatic
        @Throws(IOException::class)
        fun invalidate(gameDir: Path, dlcRoot: Path, changed: List<String>) {
            val mods = gameDir.modsDirectory()
            val targets = changed.mapNotNullTo(hashSetOf()) { name ->
                val path = gameDir.resolve(name).toAbsolutePath().normalize()
                path.takeIf { it.startsWith(mods) || mods.startsWith(it) }
            }
            if (targets.isEmpty()) return
            withIndexLock {
                val path = dlcRoot.indexPath()
                if (!path.exists()) return@withIndexLock
                val document = DcDocuments.read(path)
                val files = document.files()
                var dirty = false
                for (name in files.keySet()) {
                    val file = mods.resolve(name).normalize()
                    if (file.ancestors().any(targets::contains)) {
                        files.put(name, "")
                        dirty = true
                    }
                }
                if (dirty) DlcDcFormatUtil.writeDocument(path, document)
            }
        }

        @OptIn(ExperimentalPathApi::class)
        private fun Path.regularFiles(): List<Path> {
            if (!isDirectory(NOFOLLOW_LINKS)) return emptyList()
            val paths = mutableListOf<Path>()
            visitFileTree {
                onVisitFile { path, attributes ->
                    if (attributes.isRegularFile) paths.add(path)
                    CONTINUE
                }
            }
            paths.sort()
            return paths
        }

        private fun Path.ancestors() = generateSequence(this) { it.parent }

        private fun isSafeFile(mods: Path, file: Path) =
            file.startsWith(mods) && file.isRegularFile(NOFOLLOW_LINKS) &&
                file.ancestors().takeWhile { it.startsWith(mods) }.none { it.isSymbolicLink() }

        private fun DcDocument.files() = caseSensitive(true).run {
            if (!root().has("files")) root().put("files", DcObject())
            category("files") ?: throw IOException("Invalid update hash list: files must be an object")
        }

        private fun Path.modsDirectory() = resolve("mods").toAbsolutePath().normalize()
        private fun Path.indexPath() = resolve("tmp/update/hash_list.dc")

        private inline fun <T> withIndexLock(work: () -> T): T = try {
            indexLock.lockInterruptibly()
            try {
                work()
            } finally {
                indexLock.unlock()
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted while organizing update resources", error)
        } catch (error: IOException) {
            throw error
        } catch (error: Exception) {
            throw IOException("Failed to organize update resources", error)
        }
    }
}
