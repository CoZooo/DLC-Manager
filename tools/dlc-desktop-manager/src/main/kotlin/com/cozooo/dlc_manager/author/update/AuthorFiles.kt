package com.cozooo.dlc_manager.author.update

import com.cozooo.dlc_manager.core.DlcPathUtil
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.FileSystems
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.DosFileAttributeView
import java.security.MessageDigest
import java.text.Normalizer
import java.util.HexFormat

internal fun checkAuthorTask() {
    if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Author task cancelled")
}

internal fun InputStream.copyAndHash(output: OutputStream = OutputStream.nullOutputStream(), size: Long? = null): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(65536)
    var remaining = size ?: Long.MAX_VALUE
    while (remaining > 0) {
        checkAuthorTask()
        val count = read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
        if (count < 0) {
            if (size != null) throw IOException("Truncated file")
            break
        }
        output.write(buffer, 0, count)
        digest.update(buffer, 0, count)
        remaining -= count
    }
    return HexFormat.of().formatHex(digest.digest())
}

internal fun Path.sha256(): String = Files.newInputStream(this, NOFOLLOW_LINKS).use { it.copyAndHash() }

internal fun Path.writeAuthorFile(text: String) {
    val temp = Files.createTempFile(parent, ".author-", ".pending")
    try {
        Files.writeString(temp, text)
        Files.move(temp, this, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}

internal inline fun <T> withAuthorTemp(parent: Path, block: (Path) -> T): T {
    val root = Files.createTempDirectory(parent, ".work-")
    try {
        return block(root)
    } finally {
        Files.walk(root).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { path ->
                try {
                    Files.deleteIfExists(path)
                } catch (failure: AccessDeniedException) {
                    val dos = Files.getFileAttributeView(path, DosFileAttributeView::class.java, NOFOLLOW_LINKS)
                    if (dos == null || !dos.readAttributes().isReadOnly || !Files.isRegularFile(path, NOFOLLOW_LINKS)) throw failure
                    dos.setReadOnly(false)
                    Files.deleteIfExists(path)
                }
            }
        }
    }
}

private val deviceName = Regex("""(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\..*)?""")

internal fun isSafePackPath(path: String): Boolean {
    if (DlcPathUtil.normalizeRelativePath(path) != path || path.any { it.isISOControl() || it in "\\:*?\"<>|" }) return false
    val parts = path.split('/')
    return parts.indices.all { index ->
        val name = if (index == parts.lastIndex) parts[index].trimStart(' ') else parts[index]
        name.isNotEmpty() && name == name.trim() && !name.endsWith('.') &&
            !name.equals(".git", true) && !deviceName.matches(name.lowercase())
    }
}

internal fun checkPackPath(path: String) {
    if (!isSafePackPath(path)) throw AuthorInputError("invalid_file_name", path)
}

internal fun packPathKey(path: String): String = Normalizer.normalize(path, Normalizer.Form.NFC).lowercase()

internal fun Path.futureRealPath(): Path {
    val absolute = toAbsolutePath().normalize()
    if (Files.exists(absolute, NOFOLLOW_LINKS)) return absolute.toRealPath()
    val base = absolute.parent ?: throw IOException("Invalid directory: $absolute")
    return base.futureRealPath().resolve(absolute.fileName)
}

internal fun isExcludedDirectory(path: String): Boolean = when (path.lowercase()) {
    ".git", ".github", "saves", "logs", "crash-reports", "screenshots", "dlc/tmp", "dlc/update",
    "dlc/update_tmp", "tools/update-pack", "backups" -> true
    else -> path.substringAfterLast('/').equals(".git", true)
}

internal class AuthorExclusions(patterns: List<String>, skippedLinks: Set<String> = emptySet()) {
    private val links = skippedLinks.mapTo(hashSetOf(), ::packPathKey)
    private val protectedParents = buildSet {
        for (link in links) {
            var parent = link.substringBeforeLast('/', "")
            while (parent.isNotEmpty() && add(parent)) parent = parent.substringBeforeLast('/', "")
        }
    }
    private val matchers = patterns.map { pattern ->
        require(pattern.isNotBlank() && !pattern.startsWith('/') && '\\' !in pattern &&
            pattern.split('/').none { it == ".." }) { "Invalid relative glob: $pattern" }
        FileSystems.getDefault().getPathMatcher("glob:${pattern.trimEnd('/')}")
    }

    fun excludes(name: String): Boolean {
        if (links.isNotEmpty()) {
            var key = packPathKey(name)
            if (key in protectedParents) return true
            while (key.isNotEmpty()) {
                if (key in links) return true
                key = key.substringBeforeLast('/', "")
            }
        }
        if (matchers.isEmpty() || name.isEmpty()) return false
        var path: Path? = Path.of(name)
        while (path != null) {
            val current = path
            if (matchers.any { it.matches(current) }) return true
            path = current.parent
        }
        return false
    }
}
