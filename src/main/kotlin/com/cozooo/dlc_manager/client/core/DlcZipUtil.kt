package com.cozooo.dlc_manager.client.core

import com.cozooo.dlc_manager.core.deleteTreeQuietly
import com.cozooo.dlc_manager.core.ensureParentDirectories
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Path
import java.util.function.Predicate
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.outputStream

object DlcZipUtil {
    @JvmStatic
    @Throws(IOException::class)
    fun createUniqueDir(baseDir: Path?, prefix: String?): Path {
        if (baseDir == null) {
            throw IOException("Base directory is not available")
        }
        val normalizedBase = baseDir.toAbsolutePath().normalize()
        normalizedBase.createDirectories()
        val safePrefix = sanitizePrefix(prefix)
        while (true) {
            val candidate = normalizedBase.resolve("$safePrefix-${System.nanoTime()}").normalize()
            if (!candidate.startsWith(normalizedBase)) {
                throw IOException("Invalid zip staging directory")
            }
            try {
                return candidate.createDirectory()
            } catch (_: FileAlreadyExistsException) {
            }
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun extractZip(zipPath: Path?, targetRoot: Path?) {
        extractZip(zipPath, targetRoot, Predicate { true })
    }

    @JvmStatic
    @Throws(IOException::class)
    fun extractZip(zipPath: Path?, targetRoot: Path?, include: Predicate<String>) {
        if (zipPath == null || !zipPath.isRegularFile()) {
            throw IOException("Archive is not a file")
        }
        if (targetRoot == null) {
            throw IOException("Target directory is not available")
        }
        val normalizedRoot = targetRoot.toAbsolutePath().normalize()
        normalizedRoot.createDirectories()
        ZipFile(zipPath.toFile(), StandardCharsets.UTF_8).use { zip ->
            val entries = zip.entries().asSequence().filter { include.test(it.name.replace('\\', '/')) }.sortedBy { it.name }.toList()
            for (entry in entries) {
                extractEntry(zip, entry, normalizedRoot)
            }
        }
    }

    @JvmStatic
    fun deleteRecursive(path: Path?) {
        path?.deleteTreeQuietly()
    }

    private fun extractEntry(zip: ZipFile, entry: ZipEntry, targetRoot: Path) {
        val name = entry.name ?: return
        val normalizedName = name.replace('\\', '/')
        if (normalizedName.isBlank() ||
            normalizedName.startsWith("/") ||
            normalizedName.contains('\u0000') ||
            normalizedName.startsWith("__MACOSX/") ||
            normalizedName.startsWith("._") ||
            isDsStoreEntry(normalizedName)
        ) {
            return
        }
        val target = targetRoot.resolve(normalizedName).normalize()
        if (!target.startsWith(targetRoot)) {
            return
        }
        if (entry.isDirectory) {
            target.createDirectories()
            return
        }
        target.ensureParentDirectories()
        zip.getInputStream(entry).use { input ->
            target.outputStream().use { output ->
                input.copyTo(output)
            }
        }
    }

    private fun sanitizePrefix(prefix: String?): String {
        val value = prefix?.trim().orEmpty()
        if (value.isBlank()) {
            return "archive"
        }
        val sanitized = value.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return if (sanitized.isBlank()) "archive" else sanitized
    }

    private fun isDsStoreEntry(name: String): Boolean {
        return name == ".DS_Store" || name.endsWith("/.DS_Store")
    }
}
