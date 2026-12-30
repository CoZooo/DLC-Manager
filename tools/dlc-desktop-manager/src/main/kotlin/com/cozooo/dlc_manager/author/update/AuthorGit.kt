package com.cozooo.dlc_manager.author.update

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

private val objectId = Regex("[0-9a-f]{40}|[0-9a-f]{64}")
internal fun gitId(value: String): String = value.also { require(objectId.matches(it)) { "Invalid Git object ID" } }
internal fun gitObjectFormat(id: String): String = if (gitId(id).length == 64) "sha256" else "sha1"

internal class GitUnavailableException(cause: IOException) : IOException("Unable to start Git", cause)

internal class AuthorGit(private val directory: Path, private val linked: GitSource? = null) {
    private val repository = linked?.gitDir ?: directory.resolve("objects.git")
    private val objects = directory.resolve("objects")

    private fun process(args: List<String>, source: Path?): ProcessBuilder {
        val command = mutableListOf("git", "--no-pager", "--no-optional-locks", "--no-replace-objects", "--literal-pathspecs")
        if (source == null) command.add("--git-dir=$repository") else command.addAll(listOf("-C", source.toString()))
        command.addAll(listOf("-c", "core.quotePath=false", "-c", "gc.auto=0", "-c", "maintenance.auto=false",
            "-c", "core.fsmonitor=false", "-c", "core.hooksPath=${directory.resolve("no-hooks")}",
            "-c", "core.splitIndex=false", "-c", "core.sparseCheckout=false", "-c", "index.sparse=false"))
        command.addAll(args)
        return ProcessBuilder(command).apply {
            directory(directory.toFile())
            environment().keys.removeIf { it.startsWith("GIT_") }
            environment()["GIT_TERMINAL_PROMPT"] = "0"
            environment()["GIT_NO_LAZY_FETCH"] = "1"
            environment()["GIT_ALLOW_PROTOCOL"] = ""
            if (source == null && linked != null) {
                // Git 写入时会刷新备用对象的修改时间，只有读操作才能挂载原仓库。
                environment()["GIT_INDEX_FILE"] = directory.resolve("index").toString()
                environment()["GIT_OBJECT_DIRECTORY"] = objects.toString()
                if (args.first() == "cat-file" || args.first() == "diff") {
                    environment()["GIT_ALTERNATE_OBJECT_DIRECTORIES"] = quotePath(linked.objects)
                }
            }
        }
    }

    fun command(vararg args: String, input: String = "", source: Path? = null): String {
        checkAuthorTask()
        val log = Files.createTempFile(directory, "command-", ".log")
        val result = Files.createTempFile(directory, "result-", ".tmp")
        try {
            val builder = process(args.toList(), source).redirectOutput(result.toFile()).redirectError(log.toFile())
            val process = try {
                builder.start()
            } catch (e: IOException) {
                throw GitUnavailableException(e)
            }
            try {
                process.outputStream.bufferedWriter().use { it.write(input) }
                if (!process.waitFor(120, TimeUnit.SECONDS)) throw IOException("Git timed out: ${args.first()}")
                if (process.exitValue() != 0) throw IOException("Git: " + Files.readString(log).trim().take(2000))
                return Files.readString(result).trimEnd('\n', '\r')
            } finally {
                if (process.isAlive) process.destroyForcibly().onExit().join()
            }
        } finally {
            Files.deleteIfExists(result)
            Files.deleteIfExists(log)
        }
    }

    fun init(format: String? = null) {
        if (linked != null) {
            Files.createDirectory(objects)
        } else if (format != null) {
            command("init", "--bare", "--quiet", "--object-format=$format")
        } else {
            command("init", "--bare", "--quiet")
        }
    }

    private fun quotePath(path: Path): String =
        "\"" + path.toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private val committed: Set<String> by lazy {
        if (linked == null) return@lazy emptySet()
        val head = command("rev-parse", "--revs-only", "HEAD^{commit}", source = linked.source)
        if (head.isBlank()) return@lazy emptySet()
        command("ls-tree", "-r", "-z", gitId(head), "--", ".", source = linked.source)
            .splitToSequence('\u0000').filter { it.substringBefore('\t').contains(" blob ") }
            .mapTo(hashSetOf()) { gitId(it.substringBefore('\t').substringAfterLast(' ')) }
    }

    private fun hashObjects(paths: List<Path>, write: Boolean): List<String> {
        val input = paths.joinToString("") { quotePath(it) + "\n" }
        val results = if (write) {
            command("hash-object", "-w", "--no-filters", "--stdin-paths", input = input)
        } else {
            command("hash-object", "--no-filters", "--stdin-paths", input = input)
        }.lines()
        check(results.size == paths.size) { "Incomplete Git batch" }
        return results.map(::gitId)
    }

    fun store(paths: List<Path>): List<String> {
        if (committed.isEmpty()) return hashObjects(paths, write = true)
        val ids = hashObjects(paths, write = false)
        val local = ids.indices.filter { ids[it] !in committed }
        if (local.isNotEmpty()) {
            check(hashObjects(local.map(paths::get), write = true) == local.map(ids::get)) { "Changed Git objects" }
        }
        return ids
    }

    fun verifyBlobs(files: Collection<PackFile>) {
        if (linked == null || files.isEmpty()) return
        val ids = files.mapTo(linkedSetOf()) { gitId(it.blob) }
        val result = command("cat-file", "--batch-check=%(objecttype)", input = ids.joinToString("") { "$it\n" })
        val types = result.lines()
        if (types.size != ids.size || types.any { it != "blob" }) throw AuthorInputError("git_history_missing")
    }

    fun snapshot(files: Map<String, PackFile>): String {
        verifyBlobs(files.values)
        val entries = buildString {
            for ((name, file) in files) {
                checkPackPath(name)
                append(if (file.executable) "100755 " else "100644 ")
                append(gitId(file.blob)).append('\t').append(name).append('\u0000')
            }
        }
        command("read-tree", "--empty")
        command("update-index", "-z", "--index-info", input = entries)
        val tree = gitId(if (linked == null) command("write-tree") else command("write-tree", "--missing-ok"))
        if (linked == null) command("update-ref", "refs/author/preview", tree)
        return tree
    }

    fun retain(tree: String) {
        if (linked == null) command("update-ref", "refs/author/snapshots/${gitId(tree)}", tree)
    }

    fun diff(from: String, to: String, path: String, small: Boolean): String =
        command("diff", "--no-ext-diff", "--no-textconv", "--no-color", if (small) "--patch-with-stat" else "--stat",
            gitId(from), gitId(to), "--", path)

    fun blobs(source: Path? = null) = Blobs(process(listOf("cat-file", "--batch"), source))

    class Blobs(builder: ProcessBuilder) : Closeable {
        private val process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start()
        private val output = process.outputStream
        private val input = BufferedInputStream(process.inputStream)

        fun read(file: PackFile): ByteArray {
            require(file.size <= 8 * 1024 * 1024) { "DC file too large for semantic comparison" }
            val bytes = ByteArrayOutputStream()
            copy(file, bytes)
            return bytes.toByteArray()
        }

        fun copy(file: PackFile, target: OutputStream) {
            check(copyObject(file.blob, target) == file.sha256) { "Git snapshot checksum mismatch" }
        }

        fun copyObject(id: String, target: OutputStream): String = readObject(id) { target }.sha256

        fun readObject(id: String, target: (Long) -> OutputStream): PackFile {
            checkAuthorTask()
            output.write((gitId(id) + "\n").toByteArray())
            output.flush()
            val header = buildString {
                while (length < 128) {
                    val byte = input.read()
                    if (byte < 0) throw IOException("Git stopped while reading $id")
                    if (byte == 10) break
                    append(byte.toChar())
                }
            }
            require(header.startsWith("$id blob ")) { "Missing Git blob: $id" }
            val size = header.substringAfterLast(' ').toLong()
            require(size >= 0)
            val hash = input.copyAndHash(target(size), size)
            check(input.read() == 10) { "Invalid Git object boundary" }
            return PackFile(id, hash, size)
        }

        override fun close() {
            process.destroyForcibly().onExit().join()
            input.close()
            output.close()
        }
    }
}
