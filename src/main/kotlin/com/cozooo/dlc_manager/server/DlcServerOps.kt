package com.cozooo.dlc_manager.server

import com.cozooo.dlc_manager.core.DlcTmpPaths
import com.cozooo.dlc_manager.core.copyTreeTo
import com.cozooo.dlc_manager.core.deleteTree
import com.cozooo.dlc_manager.core.ensureParentDirectories
import java.io.BufferedWriter
import java.io.IOException
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.io.path.bufferedWriter
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory

object DlcServerOps {
    private val stampFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS")

    fun begin(dlcRoot: Path?, gameDir: Path?, name: String?): ServerOpContext {
        val stamp = LocalDateTime.now().format(stampFormat)
        val safeName = if (name == null || name.isBlank()) "op" else name.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val root = DlcTmpPaths.resolve(dlcRoot, "server_ops", stamp + "_" + safeName)!!
        val backup = root.resolve("backup")
        val logPath = root.resolve("log.txt")
        try {
            backup.createDirectories()
        } catch (_: IOException) {
        }
        return ServerOpContext(root, backup, logPath, gameDir)
    }

    class ServerOpContext(
        private val root: Path,
        private val backupRoot: Path?,
        private val logPath: Path,
        private val gameDir: Path?,
    ) : AutoCloseable {
        private var writer: BufferedWriter? = null

        fun getRoot(): Path {
            return root
        }

        fun log(message: String?) {
            if (message == null) {
                return
            }
            try {
                if (writer == null) {
                    logPath.ensureParentDirectories()
                    writer = logPath.bufferedWriter()
                }
                writer!!.write(message)
                writer!!.newLine()
                writer!!.flush()
            } catch (_: IOException) {
            }
        }

        fun backupIfExists(target: Path?) {
            if (target == null || !target.exists()) {
                return
            }
            val backupPath = resolveBackupPath(target) ?: return
            try {
                if (target.isDirectory()) {
                    copyRecursive(target, backupPath)
                } else {
                    backupPath.ensureParentDirectories()
                    target.copyTo(backupPath, overwrite = true)
                }
                log("BACKUP ${displayPath(target)}")
            } catch (_: IOException) {
            }
        }

        fun deleteRecursive(target: Path?) {
            if (target == null || !target.exists()) {
                return
            }
            try {
                target.deleteTree()
                log("DELETE ${displayPath(target)}")
            } catch (_: IOException) {
            }
        }

        private fun resolveBackupPath(target: Path): Path? {
            if (backupRoot == null) {
                return null
            }
            val normalizedTarget = target.normalize()
            if (gameDir != null) {
                val normalizedRoot = gameDir.normalize()
                if (normalizedTarget.startsWith(normalizedRoot)) {
                    val relative = normalizedRoot.relativize(normalizedTarget)
                    return backupRoot.resolve(relative)
                }
            }
            return backupRoot.resolve(normalizedTarget.fileName)
        }

        fun displayPath(target: Path?): String {
            if (target == null) {
                return ""
            }
            val normalizedTarget = target.normalize()
            if (gameDir != null) {
                val normalizedRoot = gameDir.normalize()
                if (normalizedTarget.startsWith(normalizedRoot)) {
                    return normalizedRoot.relativize(normalizedTarget).toString().replace('\\', '/')
                }
            }
            return target.toString()
        }

        override fun close() {
            if (writer != null) {
                try {
                    writer!!.close()
                } catch (_: IOException) {
                }
                writer = null
            }
        }
    }

    @Throws(IOException::class)
    fun copyRecursive(source: Path, target: Path) {
        source.copyTreeTo(target, replaceExisting = true)
    }
}
