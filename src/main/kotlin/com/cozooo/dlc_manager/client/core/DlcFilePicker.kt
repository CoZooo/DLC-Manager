package com.cozooo.dlc_manager.client.core

import com.cozooo.dlc_manager.core.DlcPaths
import org.lwjgl.system.MemoryStack
import org.lwjgl.util.tinyfd.TinyFileDialogs
import java.nio.file.Path

object DlcFilePicker {
    fun pickUpdateZip(title: String?): Path? = pickArchive(title, false)

    fun pickPackArchive(title: String?): Path? = pickArchive(title, true)

    private fun pickArchive(title: String?, pack: Boolean): Path? = pick(
        native = {
            val gameDir = DlcPaths.gameDir()
            val defaultPath = gameDir.toString() + gameDir.fileSystem.separator
            MemoryStack.stackPush().use { stack ->
                val zip = stack.UTF8("*.zip")
                val filters = if (pack) stack.pointers(zip, stack.UTF8("*.mrpack")) else stack.pointers(zip)
                TinyFileDialogs.tinyfd_openFileDialog(
                    title.orEmpty(), defaultPath, filters, if (pack) "zip, mrpack" else "zip", false,
                )
            }
        },
        mac = {
            val types = if (pack) "{\"zip\", \"mrpack\"}" else "{\"zip\"}"
            appleDialog("choose file of type $types", title ?: "Import Update", DlcPaths.gameDir().toString())
        },
        openFolderOnFailure = true,
    )

    fun pickAnyFile(title: String?): Path? = pickAnyFile(null, title)

    fun pickAnyFile(defaultDir: Path?, title: String?): Path? = pick(
        native = {
            val defaultPath = defaultDir?.let { it.toString() + it.fileSystem.separator }.orEmpty()
            TinyFileDialogs.tinyfd_openFileDialog(title.orEmpty(), defaultPath, null, null, false)
        },
        mac = { appleDialog("choose file", title ?: "Select File", defaultDir?.toString()) },
    )

    fun pickSaveFile(title: String?, suggestedName: String?): Path? = pick(
        native = { TinyFileDialogs.tinyfd_saveFileDialog(title.orEmpty(), suggestedName.orEmpty(), null, null) },
        mac = { appleDialog("choose file name", title ?: "Save File", suggestedName) },
    )

    fun pickFolder(title: String?): Path? = pick(
        native = { TinyFileDialogs.tinyfd_selectFolderDialog(title.orEmpty(), "") },
        mac = { appleDialog("choose folder", title ?: "Select Folder") },
    )

    private inline fun pick(native: () -> String?, mac: () -> String?, openFolderOnFailure: Boolean = false): Path? {
        try {
            return native()?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
        } catch (_: LinkageError) {
        } catch (_: Exception) {
        }
        val osName = System.getProperty("os.name", "").lowercase()
        if (osName.contains("mac")) {
            try {
                return mac()?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            } catch (_: Exception) {
            }
        }
        if (openFolderOnFailure) openGameDir(osName)
        return null
    }

    private fun appleDialog(command: String, title: String, initial: String? = null): String? {
        val defaults = when {
            initial.isNullOrBlank() -> ""
            command == "choose file name" -> " default name (item 2 of argv)"
            else -> " default location POSIX file (item 2 of argv)"
        }
        val script = """
            on run argv
                return POSIX path of ($command with prompt (item 1 of argv)$defaults)
            end run
        """.trimIndent()
        val process = ProcessBuilder("/usr/bin/osascript", "-e", script, "--", title, initial.orEmpty())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText().trimEnd('\r', '\n') }
        return output.takeIf { process.waitFor() == 0 }
    }

    private fun openGameDir(osName: String) {
        val opener = when {
            osName.contains("mac") -> "/usr/bin/open"
            osName.contains("win") -> "explorer"
            else -> "xdg-open"
        }
        try {
            ProcessBuilder(opener, DlcPaths.gameDir().toString()).start()
        } catch (_: Exception) {
        }
    }
}
