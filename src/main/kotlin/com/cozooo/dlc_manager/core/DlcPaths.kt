package com.cozooo.dlc_manager.core

import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.moveTo

object DlcPaths {
    private const val MANAGER_CONFIG_DIR = "dlc_manager"

    @JvmStatic
    @Throws(IOException::class)
    fun createMissingDirectories(directory: Path?): List<Path> {
        if (directory == null) return emptyList()
        val missing = ArrayList<Path>()
        var current: Path? = directory.toAbsolutePath().normalize()
        while (current != null && !current.exists()) {
            missing.add(0, current)
            current = current.parent
        }
        directory.createDirectories()
        return missing
    }

    @JvmStatic
    fun gameDir(): Path {
        return DlcPlatformServices.gameDir()
    }

    @JvmStatic
    fun dlcRoot(): Path {
        return DlcConfig.getDlcRoot()
    }

    @JvmStatic
    fun tmpRoot(): Path {
        return dlcRoot().resolve("tmp")
    }

    @JvmStatic
    fun managerConfigDir(): Path {
        return DlcPlatformServices.configDir().resolve(MANAGER_CONFIG_DIR).toAbsolutePath().normalize()
    }

    @JvmStatic
    fun versionConfigPath(): Path = managerConfigDir().resolve("version.dc")

    @JvmStatic
    fun noticeConfigPath(): Path = managerConfigDir().resolve("notice.dc")

    @JvmStatic
    fun resolveVersionConfigPath(dlcRoot: Path?): Path {
        val canonical = versionConfigPath()
        if (canonical.exists()) return canonical
        val legacy = legacyDlcConfigPath(dlcRoot, "version")
        return migrateLegacyDlcConfigFile(legacy, canonical)
    }

    @JvmStatic
    fun resolveNoticeConfigPath(dlcRoot: Path?): Path {
        val canonical = noticeConfigPath()
        if (canonical.exists()) return canonical
        val legacy = legacyDlcConfigPath(dlcRoot, "notice")
        return migrateLegacyDlcConfigFile(legacy, canonical)
    }

    @JvmStatic
    fun legacyDlcConfigPath(dlcRoot: Path?, fileName: String): Path? {
        if (dlcRoot == null || fileName.isBlank()) return null
        return DlcDcFormatUtil.resolveConfigPath(dlcRoot.resolve("info"), fileName)
    }

    private fun migrateLegacyDlcConfigFile(legacy: Path?, canonical: Path): Path {
        if (legacy == null || !legacy.exists()) return canonical
        return try {
            canonical.parent?.createDirectories()
            try {
                legacy.moveTo(canonical, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: IOException) {
                legacy.moveTo(canonical)
            }
            canonical
        } catch (_: IOException) {
            legacy
        }
    }

    @JvmStatic
    fun migrateLegacyConfigFile(fileName: String): Path {
        val target = tmpRoot().resolve(fileName)
        val legacy = DlcPlatformServices.configDir().resolve("dlc_manager").resolve(fileName)
        if (target.exists() || !legacy.exists()) {
            return target
        }
        return try {
            target.parent?.createDirectories()
            try {
                legacy.moveTo(target, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: IOException) {
                legacy.moveTo(target)
            }
            target
        } catch (_: IOException) {
            legacy
        }
    }

    @JvmStatic
    fun modsDir(): Path {
        return gameDir().resolve("mods")
    }

    @JvmStatic
    fun resourcePacksDir(): Path {
        return DlcConfig.getResourcepackRoot()
    }

    @JvmStatic
    fun taczDir(): Path {
        return DlcConfig.getTaczRoot()
    }

    @JvmStatic
    fun datapackStagingDir(): Path {
        return DlcConfig.getDatapackRoot()
    }

    @JvmStatic
    fun resolveAppliedTarget(raw: String?): Path? {
        var path = parsePathLenient(raw) ?: return null
        if (!path.isAbsolute) {
            path = gameDir().resolve(path)
        }
        return path.normalize()
    }

    @JvmStatic
    fun resolveAgainstGameDir(raw: String?): Path? {
        var path = parsePathLenient(raw) ?: return null
        if (!path.isAbsolute) {
            path = gameDir().resolve(path)
        }
        return path.normalize()
    }

    @JvmStatic
    fun parsePathLenient(raw: String?): Path? {
        if (raw.isNullOrBlank()) {
            return null
        }
        val normalizedSeparators = raw.replace('\\', '/')
        try {
            return Path.of(normalizedSeparators)
        } catch (_: InvalidPathException) {
        }
        val repaired = repairEscapedControlChars(normalizedSeparators)
        if (repaired == normalizedSeparators || repaired.isBlank()) {
            return null
        }
        return try {
            Path.of(repaired)
        } catch (_: InvalidPathException) {
            null
        }
    }

    @JvmStatic
    fun isAppliedTargetDirectory(raw: String?, resolved: Path?, source: Path?): Boolean {
        if (raw != null && (raw.endsWith("/") || raw.endsWith("\\"))) {
            return true
        }
        if (source != null && source.isDirectory()) {
            return true
        }
        if (resolved == null) {
            return false
        }
        if (!resolved.exists()) {
            return true
        }
        return resolved.isDirectory()
    }

    private fun repairEscapedControlChars(raw: String): String {
        var changed = false
        val repaired = buildString(raw.length + 8) {
            for (ch in raw) {
                when (ch) {
                    '\t' -> {
                        append('\\').append('t')
                        changed = true
                    }
                    '\n' -> {
                        append('\\').append('n')
                        changed = true
                    }
                    '\r' -> {
                        append('\\').append('r')
                        changed = true
                    }
                    '\b' -> {
                        append('\\').append('b')
                        changed = true
                    }
                    '\u000C' -> {
                        append('\\').append('f')
                        changed = true
                    }
                    else -> append(ch)
                }
            }
        }
        return if (changed) repaired else raw
    }
}
