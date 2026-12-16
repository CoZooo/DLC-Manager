package com.cozooo.dlc_manager.core

import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.visitFileTree

internal fun Path.ensureParentDirectories(): Path = apply { parent?.createDirectories() }

internal fun Path?.existsRegularFile(): Boolean = this != null && isRegularFile()

internal fun Path?.existsDirectory(): Boolean = this != null && isDirectory()

internal fun Path.listDirectoryEntriesOrEmpty(glob: String = "*"): List<Path> =
    if (isDirectory()) listDirectoryEntries(glob) else emptyList()

@OptIn(ExperimentalPathApi::class)
internal fun Path.deleteTree(
    ignoreVisitFailures: Boolean = false,
    onDelete: (Path) -> Unit = { it.deleteIfExists() },
) {
    if (!exists(LinkOption.NOFOLLOW_LINKS)) return
    if (!isDirectory(LinkOption.NOFOLLOW_LINKS)) {
        onDelete(this)
        return
    }
    visitFileTree {
        onVisitFile { file, _ ->
            onDelete(file)
            FileVisitResult.CONTINUE
        }
        if (ignoreVisitFailures) {
            onVisitFileFailed { file, _ ->
                onDelete(file)
                FileVisitResult.CONTINUE
            }
        }
        onPostVisitDirectory { dir, exc ->
            if (exc != null && !ignoreVisitFailures) throw exc
            onDelete(dir)
            FileVisitResult.CONTINUE
        }
    }
}

internal fun Path.deleteTreeQuietly() {
    try {
        deleteTree()
    } catch (_: IOException) {
    }
}

@OptIn(ExperimentalPathApi::class)
internal fun Path.copyTreeTo(
    target: Path,
    replaceExisting: Boolean = true,
    onCreateDir: (Path) -> Unit = { it.createDirectories() },
    onCopyFile: (Path, Path) -> Unit = { src, dst ->
        dst.ensureParentDirectories()
        src.copyTo(dst, overwrite = replaceExisting)
    },
) {
    if (isDirectory()) {
        visitFileTree {
            onPreVisitDirectory { dir, _ ->
                onCreateDir(target.resolve(relativize(dir)))
                FileVisitResult.CONTINUE
            }
            onVisitFile { file, _ ->
                onCopyFile(file, target.resolve(relativize(file)))
                FileVisitResult.CONTINUE
            }
        }
    } else {
        onCopyFile(this, target)
    }
}

@OptIn(ExperimentalPathApi::class)
internal fun Path.walkRegularFilesFollowLinks(): List<Path> {
    if (!isDirectory()) return emptyList()
    return buildList {
        visitFileTree(followLinks = true) {
            onVisitFile { file, attrs ->
                if (attrs.isRegularFile || file.isRegularFile()) add(file)
                FileVisitResult.CONTINUE
            }
            onVisitFileFailed { _, _ -> FileVisitResult.CONTINUE }
        }
    }
}
