package com.cozooo.dlc_manager.client.download

import java.io.IOException
import java.net.URI
import java.nio.file.Path
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.util.Base64
import java.util.HexFormat
import kotlin.io.path.inputStream

object DlcDownloadUtil {
    @JvmStatic
    fun extractFileNameFromUrl(url: String?): String? {
        return try {
            val path = URI.create(url).rawPath
            val idx = path.lastIndexOf('/')
            if (idx >= 0 && idx + 1 < path.length) {
                val name = decodeUrlPathSegment(path.substring(idx + 1))
                sanitizeFileName(name)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    @JvmStatic
    fun sanitizeFileName(name: String?): String? {
        val cleaned = stripQuery(name)
        return if (isLikelyFileName(cleaned)) cleaned else null
    }

    @JvmStatic
    fun isLikelyFileName(name: String?): Boolean {
        if (name == null) {
            return false
        }
        val trimmed = name.trim()
        if (trimmed.contains('/') || trimmed.contains('\\')) {
            return false
        }
        val dot = trimmed.lastIndexOf('.')
        if (dot <= 0 || dot >= trimmed.length - 1) {
            return false
        }
        val ext = trimmed.substring(dot + 1)
        return ext.length <= 10
    }

    @JvmStatic
    fun stripQuery(name: String?): String? = name?.substringBefore('?')?.substringBefore('#')

    @JvmStatic
    fun decodeUrlPathSegment(segment: String?): String? {
        if (segment == null || '%' !in segment) return segment
        val bytes = segment.encodeToByteArray()
        var read = 0
        var written = 0
        while (read < bytes.size) {
            if (bytes[read] == '%'.code.toByte() && read + 2 < bytes.size) {
                val hi = hexValue(bytes[read + 1].toInt().toChar())
                val lo = hexValue(bytes[read + 2].toInt().toChar())
                if (hi >= 0 && lo >= 0) {
                    bytes[written++] = ((hi shl 4) + lo).toByte()
                    read += 3
                    continue
                }
            }
            bytes[written++] = bytes[read++]
        }
        return bytes.decodeToString(endIndex = written)
    }

    private fun hexValue(c: Char): Int {
        return when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> 10 + (c - 'a')
            in 'A'..'F' -> 10 + (c - 'A')
            else -> -1
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun computeHashHex(file: Path?, algorithm: String?): String? =
        computeHashBytes(file, algorithm)?.let(HexFormat.of()::formatHex)

    @JvmStatic
    @Throws(IOException::class)
    fun computeMd5Base64(file: Path?): String? =
        computeHashBytes(file, "MD5")?.let(Base64.getEncoder()::encodeToString)

    internal fun matchesContentMd5(file: Path, expected: String?): Boolean {
        val hash = computeHashBytes(file, "MD5") ?: return false
        return expected.equals(HexFormat.of().formatHex(hash), ignoreCase = true) ||
            expected.equals(Base64.getEncoder().encodeToString(hash), ignoreCase = true)
    }

    internal fun matchesHashes(file: Path, sha512: String, sha1: String): Boolean {
        val strong = digest("SHA-512") ?: return false
        val legacy = digest("SHA-1") ?: return false
        file.updateDigests(strong, legacy)
        val hex = HexFormat.of()
        return sha512.equals(hex.formatHex(strong.digest()), ignoreCase = true) &&
            sha1.equals(hex.formatHex(legacy.digest()), ignoreCase = true)
    }

    private fun digest(algorithm: String): MessageDigest? = try {
        MessageDigest.getInstance(algorithm)
    } catch (_: NoSuchAlgorithmException) {
        null
    }

    private fun computeHashBytes(file: Path?, algorithm: String?): ByteArray? {
        if (file == null || algorithm.isNullOrBlank()) return null
        val digest = digest(algorithm) ?: return null
        file.updateDigests(digest)
        return digest.digest()
    }

    private fun Path.updateDigests(vararg digests: MessageDigest) {
        inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                for (digest in digests) digest.update(buffer, 0, read)
            }
        }
    }

    @JvmStatic
    fun normalizeHash(value: String?): String? {
        return value?.trim()?.replace("\"", "")
    }
}
