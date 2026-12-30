package com.cozooo.dlc_manager.author.update

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.invariantSeparatorsPathString

internal class PackLinks : AutoCloseable {
    private val windows = lazy { WindowsLinkProbe() }
    private val isWindows = File.separatorChar == '\\'

    fun linked(path: Path, attrs: BasicFileAttributes): Boolean {
        if (attrs.isRedirect()) return true
        // 目录的链接数也算上了子目录。
        if (!attrs.isRegularFile) return false
        if (isWindows) return windows.value.isLinked(path)
        val count = Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS) as Number
        return count.toLong() > 1
    }

    fun linkedBelow(root: Path, name: String): Boolean {
        var path = root
        for (part in name.split('/')) {
            path = path.resolve(part)
            val attrs = try {
                path.packAttributes()
            } catch (_: NoSuchFileException) {
                return false
            }
            if (linked(path, attrs)) return true
        }
        return false
    }

    fun walk(
        root: Path,
        skipDirectory: (String) -> Boolean = { false },
        onDirectory: (Path) -> Unit = {},
        onLink: ((String) -> Unit)? = null,
        onFile: ((Path, String, BasicFileAttributes) -> Unit)? = null,
    ) {
        val pending = ArrayDeque<Path>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            checkAuthorTask()
            val path = pending.removeLast()
            val name = root.relativize(path).invariantSeparatorsPathString
            val attrs = path.packAttributes()
            if (onFile == null && onLink == null && !attrs.isDirectory && path != root) continue
            when {
                linked(path, attrs) -> {
                    require(path != root) { "Linked source: $root" }
                    onLink?.invoke(name)
                }
                !attrs.isDirectory -> onFile?.invoke(path, name, attrs)
                name.isEmpty() || !skipDirectory(name) -> {
                    onDirectory(path)
                    Files.newDirectoryStream(path).use { children ->
                        for (child in children) pending.add(child)
                    }
                }
            }
        }
    }

    override fun close() {
        if (windows.isInitialized()) windows.value.close()
    }

    companion object {
        // Git 里看不出哪些文件是硬链接。
        fun skippedIn(root: Path, excludes: List<String> = emptyList()): Set<String> = PackLinks().use { probe ->
            val skipped = sortedSetOf<String>()
            val rules = AuthorExclusions(excludes)
            probe.walk(
                root,
                skipDirectory = { isExcludedDirectory(it) || rules.excludes(it) },
                onLink = skipped::add,
            )
            skipped
        }
    }
}

internal fun Path.packAttributes(): BasicFileAttributes =
    Files.readAttributes(this, BasicFileAttributes::class.java, NOFOLLOW_LINKS)

internal fun BasicFileAttributes.isRedirect(): Boolean = isSymbolicLink || (File.separatorChar == '\\' && isOther)

internal fun Path.isPlainDirectory(): Boolean = packAttributes().let { it.isDirectory && !it.isRedirect() }
