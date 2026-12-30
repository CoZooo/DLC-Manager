package com.cozooo.dlc_manager.author.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.author.AuthorDc
import com.cozooo.dlc_manager.core.toDcObject
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

private const val VERSION = "config/dlc_manager/version.dc"
private const val LEGACY_VERSION = "DLC/info/version.dc"
private const val LFS_HEADER = "version https://git-lfs.github.com/spec/"

internal data class PackScan(val files: Map<String, PackFile>, val skippedLinks: Set<String>)

@Serializable
private data class SnapshotIndex(val files: Map<String, PackFile>)

internal class PackSnapshots(private val directory: Path, private val linked: GitSource? = null) {
    val git = AuthorGit(directory, linked)
    private fun index(tree: String) = directory.resolve("${gitId(tree)}.dc")

    fun load(tree: String): Map<String, PackFile> {
        val files = decodeIndex(Files.readString(index(tree)))
        for ((name, file) in files) {
            checkPackPath(name)
            gitId(file.blob)
        }
        git.verifyBlobs(files.values)
        return files
    }

    fun store(files: Map<String, PackFile>, retain: Boolean = false): String {
        val tree = git.snapshot(files)
        val path = index(tree)
        if (!Files.exists(path)) path.writeAuthorFile(encodeIndex(files))
        if (retain) git.retain(tree)
        return tree
    }

    fun version(source: Path): PackVersion? = PackLinks().use { links ->
        for (name in listOf(VERSION, LEGACY_VERSION)) {
            if (links.linkedBelow(source, name)) continue
            val path = source.resolve(name)
            if (!Files.exists(path, NOFOLLOW_LINKS)) continue
            require(path.toRealPath() == path && Files.isRegularFile(path, NOFOLLOW_LINKS)) { "Invalid version file: $name" }
            return@use readVersion(path)
        }
        null
    }

    private fun readVersion(path: Path): PackVersion {
        require(Files.size(path) <= 1024 * 1024) { "version.dc exceeds 1 MiB" }
        val text = Files.newInputStream(path, NOFOLLOW_LINKS).bufferedReader().use { it.readText() }
        return UpdateManifestWriter.readVersion(text.removePrefix("\uFEFF"))
    }

    fun scan(source: Path, progress: (String) -> Unit, excludes: List<String> = emptyList()): PackScan =
        withAuthorTemp(directory) { temp ->
            val rules = AuthorExclusions(excludes)
            val skippedLinks = sortedSetOf<String>()
            require(source.isPlainDirectory() && source.toRealPath() == source) { "Invalid source: $source" }
            val batch = Batch(temp)
            PackLinks().use { links ->
                links.walk(
                    source,
                    skipDirectory = { isExcludedDirectory(it) || rules.excludes(it) },
                    onLink = skippedLinks::add,
                ) { file, name, attrs ->
                    if (UpdateManifestWriter.ignored(name) || rules.excludes(name)) return@walk
                    require(attrs.isRegularFile) { "Unsupported file: $name" }
                    progress(name)
                    val copy = batch.prepare(name, attrs.size())
                    val hash = Files.newInputStream(file, NOFOLLOW_LINKS).use { stream ->
                        Files.newOutputStream(copy).use { stream.copyAndHash(it) }
                    }
                    val after = file.packAttributes()
                    check(after.isRegularFile && !links.linked(file, after) &&
                        after.size() == attrs.size() && Files.size(copy) == attrs.size() &&
                        after.lastModifiedTime() == attrs.lastModifiedTime() && after.fileKey() == attrs.fileKey()
                    ) { "File changed during scan: $name" }
                    require(lfsPointer(copy) == null) { "Missing Git LFS content: $name" }
                    batch.add(name, copy, hash, Files.isExecutable(file))
                }
            }
            PackScan(batch.finish(), skippedLinks)
        }

    fun selected(paths: Map<String, Path>): Map<String, PackFile> = withAuthorTemp(directory) { temp ->
        val batch = Batch(temp)
        PackLinks().use { links ->
            for ((name, file) in paths) {
                checkAuthorTask()
                val attrs = file.packAttributes()
                require(attrs.isRegularFile && !links.linked(file, attrs)) { "Invalid or linked file: $file" }
                val copy = batch.prepare(name, attrs.size())
                val hash = Files.newInputStream(file, NOFOLLOW_LINKS).use { stream ->
                    Files.newOutputStream(copy).use { stream.copyAndHash(it) }
                }
                require(lfsPointer(copy) == null) { "Missing Git LFS content: $name" }
                batch.add(name, copy, hash, Files.isExecutable(file))
            }
        }
        batch.finish()
    }

    fun import(
        source: Path,
        ref: String,
        progress: (String) -> Unit,
        skippedLinks: Set<String>,
    ): Pair<Map<String, PackFile>, PackVersion?> =
        withAuthorTemp(directory) { temp ->
            val commit = gitId(git.command("rev-parse", "--verify", "--end-of-options", "$ref^{commit}", source = source))
            val links = AuthorExclusions(emptyList(), skippedLinks)
            val entries = git.command("ls-tree", "-r", "-z", commit, "--", ".", source = source)
            val batch = Batch(temp)
            val versions = mutableMapOf<String, String>()
            git.blobs(source).use { objects ->
                for (entry in entries.splitToSequence('\u0000').filter { it.isNotEmpty() }) {
                    checkAuthorTask()
                    val (mode, type, id) = entry.substringBefore('\t').split(' ')
                    val name = entry.substringAfter('\t')
                    val version = name == VERSION || name == LEGACY_VERSION
                    if (mode == "120000" || links.excludes(name)) continue
                    if (!version && UpdateManifestWriter.ignored(name)) continue
                    require(type == "blob" && mode in listOf("100644", "100755")) { "Unsupported Git entry: $name" }
                    progress(name)
                    if (version) {
                        versions[name] = id
                        continue
                    }
                    val executable = mode == "100755"
                    val copy: Path
                    val oid: String
                    if (linked == null) {
                        copy = batch.prepare(name, 0)
                        val hash = Files.newOutputStream(copy).use { objects.copyObject(id, it) }
                        val pointer = lfsPointer(copy)
                        if (pointer == null) {
                            batch.add(name, copy, hash, executable)
                            continue
                        }
                        oid = pointer
                    } else {
                        val small = ByteArrayOutputStream()
                        val blob = objects.readObject(id) { size -> if (size <= 1024) small else OutputStream.nullOutputStream() }
                        val pointer = lfsPointer(small.toByteArray())
                        if (pointer == null) {
                            batch.reuse(name, blob.copy(executable = executable))
                            continue
                        }
                        oid = pointer
                        copy = batch.prepare(name, 0)
                    }
                    val common = Path.of(git.command("rev-parse", "--path-format=absolute", "--git-common-dir", source = source))
                    val objectPath = common.resolve("lfs/objects/${oid.take(2)}/${oid.substring(2, 4)}/$oid")
                    require(Files.isRegularFile(objectPath, NOFOLLOW_LINKS)) { "Missing Git LFS object: $name" }
                    val hash = Files.newInputStream(objectPath, NOFOLLOW_LINKS).use { input ->
                        Files.newOutputStream(copy).use { input.copyAndHash(it) }
                    }
                    check(hash == oid) { "Corrupt Git LFS object: $name" }
                    batch.add(name, copy, hash, executable)
                }
                val version = (versions[VERSION] ?: versions[LEGACY_VERSION])?.let { id ->
                    val path = temp.resolve("version.dc")
                    Files.newOutputStream(path).use { objects.copyObject(id, it) }
                    readVersion(path)
                }
                batch.finish() to version
            }
        }

    private fun lfsPointer(path: Path): String? {
        if (Files.size(path) > 1024) return null
        return lfsPointer(Files.readAllBytes(path))
    }

    private fun lfsPointer(bytes: ByteArray): String? {
        val text = bytes.toString(Charsets.ISO_8859_1)
        if (!text.startsWith(LFS_HEADER)) return null
        return Regex("(?m)^oid sha256:([a-f0-9]{64})$").find(text)?.groupValues?.get(1)
            ?: throw IOException("Malformed Git LFS pointer")
    }

    private inner class Batch(private val temp: Path) {
        private val files = sortedMapOf<String, PackFile>()
        private val names = mutableSetOf<String>()
        private val pending = linkedMapOf<String, PackFile>()
        private val copies = mutableListOf<Path>()
        private var bytes = 0L

        private fun register(name: String) {
            checkPackPath(name)
            require(names.add(packPathKey(name))) { "Ambiguous file names: $name" }
        }

        fun reuse(name: String, file: PackFile) {
            register(name)
            files[name] = file
        }

        fun prepare(name: String, size: Long): Path {
            register(name)
            if (size > LIMIT - bytes) flush()
            return temp.resolve("copy-${copies.size}")
        }

        fun add(name: String, copy: Path, hash: String, executable: Boolean) {
            val size = Files.size(copy)
            pending[name] = PackFile("", hash, size, executable)
            copies.add(copy)
            bytes += size
            if (copies.size >= 128 || bytes >= LIMIT) flush()
        }

        fun finish(): Map<String, PackFile> {
            flush()
            return files
        }

        private fun flush() {
            if (copies.isEmpty()) return
            val ids = git.store(copies)
            pending.entries.forEachIndexed { i, (name, file) -> files[name] = file.copy(blob = ids[i]) }
            copies.forEach { Files.delete(it) }
            copies.clear()
            pending.clear()
            bytes = 0
        }
    }

    companion object {
        private const val LIMIT = 64L * 1024 * 1024

        fun encodeIndex(files: Map<String, PackFile>): String {
            val document = DcDocuments.readText("[files]\n").caseSensitive(true)
            val entries = document.root().getObject("files")
            for ((path, file) in files) {
                entries.put(path, AuthorDc.fields(file).toDcObject())
            }
            return DcDocuments.writeText(document)
        }

        fun decodeIndex(text: String): Map<String, PackFile> = AuthorDc.decode<SnapshotIndex>(text).files
    }
}
