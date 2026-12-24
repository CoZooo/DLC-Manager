package com.cozooo.dlc_manager.platform

import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URI
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.exists
import kotlin.io.path.isDirectory

enum class DesktopOs { MACOS, WINDOWS, LINUX, OTHER }

object PlatformDesktop {
    val currentOs: DesktopOs by lazy {
        val os = System.getProperty("os.name", "").lowercase(Locale.ROOT)
        when {
            "mac" in os || "darwin" in os -> DesktopOs.MACOS
            "win" in os -> DesktopOs.WINDOWS
            "linux" in os || "nix" in os || "nux" in os -> DesktopOs.LINUX
            else -> DesktopOs.OTHER
        }
    }

    internal val macFolderAppleScript: String = """
        on run argv
            set promptText to item 1 of argv
            set directoryPath to item 2 of argv
            try
                if directoryPath is "" then
                    set selectedFolder to choose folder with prompt promptText with invisibles and showing package contents
                else
                    set initialFolder to (POSIX file directoryPath) as alias
                    set selectedFolder to choose folder with prompt promptText default location initialFolder with invisibles and showing package contents
                end if
                return POSIX path of selectedFolder
            on error number -128
                return ""
            end try
        end run
    """.trimIndent()

    internal val macDialogAppleScript: String = """
        use framework "Foundation"
        use framework "AppKit"
        use framework "UniformTypeIdentifiers"

        property dialogResult : ""

        on run argv
            set my dialogResult to ""
            my performSelectorOnMainThread:"runDialog:" withObject:argv waitUntilDone:true
            return dialogResult
        end run

        on runDialog:args
            set argList to args as list
            set pMode to item 1 of argList as text
            set pTitle to item 2 of argList as text
            set pDir to item 3 of argList as text
            set pName to item 4 of argList as text

            set nsApp to current application's NSApplication's sharedApplication()
            nsApp's setActivationPolicy:(current application's NSApplicationActivationPolicyAccessory)
            nsApp's activateIgnoringOtherApps:true

            if pMode is "save" then
                set panel to current application's NSSavePanel's savePanel()
                panel's setCanCreateDirectories:true
                if pName is not "" then panel's setNameFieldStringValue:pName
            else
                set panel to current application's NSOpenPanel's openPanel()
                panel's setCanChooseDirectories:false
                panel's setCanChooseFiles:true
                panel's setCanCreateDirectories:false
                panel's setAllowsMultipleSelection:(pMode is "multi")
            end if

            if pTitle is not "" then panel's setTitle:pTitle
            if pDir is not "" then
                panel's setDirectoryURL:(current application's NSURL's fileURLWithPath:pDir)
            end if

            if (count of argList) > 4 then
                set extList to items 5 thru -1 of argList
                set utTypes to current application's NSMutableArray's array()
                repeat with ext in extList
                    set ut to current application's UTType's typeWithFilenameExtension:(ext as text)
                    if ut is not missing value then utTypes's addObject:ut
                end repeat
                if (utTypes's |count|()) > 0 then
                    panel's setAllowedContentTypes:utTypes
                    if pMode is "save" then panel's setAllowsOtherFileTypes:true
                end if
            end if

            set resp to panel's runModal()
            if resp is not (current application's NSModalResponseOK) then
                set my dialogResult to ""
                return
            end if

            if pMode is "multi" then
                set outLines to {}
                repeat with u in (panel's URLs())
                    set end of outLines to (u's |path|() as text)
                end repeat
                set AppleScript's text item delimiters to linefeed
                set my dialogResult to outLines as text
            else
                set my dialogResult to (panel's |URL|()'s |path|() as text)
            end if
        end runDialog:
    """.trimIndent()

    internal val windowsDialogScript: String = """
        ${'$'}ErrorActionPreference = 'Stop'
        [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new(${'$'}false)
        Add-Type -AssemblyName System.Windows.Forms
        ${'$'}mode = ${'$'}env:DLC_DIALOG_MODE
        ${'$'}title = ${'$'}env:DLC_DIALOG_TITLE
        ${'$'}dir = ${'$'}env:DLC_DIALOG_DIR
        ${'$'}name = ${'$'}env:DLC_DIALOG_NAME
        ${'$'}extsRaw = ${'$'}env:DLC_DIALOG_EXTS
        ${'$'}exts = @()
        if (-not [string]::IsNullOrWhiteSpace(${'$'}extsRaw)) {
            ${'$'}exts = ${'$'}extsRaw.Split(';', [System.StringSplitOptions]::RemoveEmptyEntries)
        }
        ${'$'}filter = ''
        if (${'$'}exts.Count -gt 0) {
            ${'$'}patterns = (${'$'}exts | ForEach-Object { "*.${'$'}_" }) -join ';'
            ${'$'}filter = "Supported Files (${'$'}patterns)|${'$'}patterns|All Files (*.*)|*.*"
        }
        ${'$'}owner = New-Object System.Windows.Forms.Form
        ${'$'}owner.TopMost = ${'$'}true
        ${'$'}owner.ShowInTaskbar = ${'$'}false
        ${'$'}owner.Width = 0
        ${'$'}owner.Height = 0
        ${'$'}owner.StartPosition = 'Manual'
        ${'$'}owner.Location = New-Object System.Drawing.Point(-32000, -32000)
        try {
            ${'$'}owner.Show()
            ${'$'}owner.Activate()
            if (${'$'}mode -eq 'dir') {
                ${'$'}dlg = New-Object System.Windows.Forms.FolderBrowserDialog
                ${'$'}dlg.ShowNewFolderButton = ${'$'}true
                if (-not [string]::IsNullOrWhiteSpace(${'$'}title)) { ${'$'}dlg.Description = ${'$'}title }
                if (-not [string]::IsNullOrWhiteSpace(${'$'}dir)) { ${'$'}dlg.SelectedPath = ${'$'}dir }
                if (${'$'}dlg.ShowDialog(${'$'}owner) -eq [System.Windows.Forms.DialogResult]::OK) {
                    [Console]::Out.WriteLine(${'$'}dlg.SelectedPath)
                }
            } elseif (${'$'}mode -eq 'save') {
                ${'$'}dlg = New-Object System.Windows.Forms.SaveFileDialog
                ${'$'}dlg.AddExtension = ${'$'}true
                if (-not [string]::IsNullOrWhiteSpace(${'$'}title)) { ${'$'}dlg.Title = ${'$'}title }
                if (-not [string]::IsNullOrWhiteSpace(${'$'}dir)) { ${'$'}dlg.InitialDirectory = ${'$'}dir }
                if (-not [string]::IsNullOrWhiteSpace(${'$'}name)) { ${'$'}dlg.FileName = ${'$'}name }
                if (${'$'}exts.Count -gt 0) {
                    ${'$'}dlg.DefaultExt = ${'$'}exts[0]
                    ${'$'}dlg.Filter = ${'$'}filter
                }
                if (${'$'}dlg.ShowDialog(${'$'}owner) -eq [System.Windows.Forms.DialogResult]::OK) {
                    [Console]::Out.WriteLine(${'$'}dlg.FileName)
                }
            } else {
                ${'$'}dlg = New-Object System.Windows.Forms.OpenFileDialog
                ${'$'}dlg.Multiselect = (${'$'}mode -eq 'multi')
                if (-not [string]::IsNullOrWhiteSpace(${'$'}title)) { ${'$'}dlg.Title = ${'$'}title }
                if (-not [string]::IsNullOrWhiteSpace(${'$'}dir)) { ${'$'}dlg.InitialDirectory = ${'$'}dir }
                if (${'$'}exts.Count -gt 0) { ${'$'}dlg.Filter = ${'$'}filter }
                if (${'$'}dlg.ShowDialog(${'$'}owner) -eq [System.Windows.Forms.DialogResult]::OK) {
                    foreach (${'$'}f in ${'$'}dlg.FileNames) {
                        [Console]::Out.WriteLine(${'$'}f)
                    }
                }
            }
        } finally {
            ${'$'}owner.Dispose()
        }
    """.trimIndent()

    suspend fun openUrl(rawUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = URI.create(rawUrl.trim())
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            require(scheme == "http" || scheme == "https") { "Unsupported URL scheme: $scheme" }
            val command = when (currentOs) {
                DesktopOs.MACOS -> listOf("open", uri.toString())
                DesktopOs.WINDOWS -> listOf("rundll32", "url.dll,FileProtocolHandler", uri.toString())
                DesktopOs.LINUX -> listOf("xdg-open", uri.toString())
                DesktopOs.OTHER -> error("Opening URLs is unsupported on this OS")
            }
            ProcessBuilder(command).start()
            Unit
        }
    }

    suspend fun openDirectory(path: Path): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = path.toAbsolutePath().normalize()
            require(normalized.exists() && normalized.isDirectory()) { "Directory does not exist: $normalized" }
            val command = when (currentOs) {
                DesktopOs.MACOS -> listOf("open", normalized.toString())
                DesktopOs.WINDOWS -> listOf("explorer.exe", normalized.toString())
                DesktopOs.LINUX -> listOf("xdg-open", normalized.toString())
                DesktopOs.OTHER -> error("Opening directories is unsupported on this OS")
            }
            ProcessBuilder(command).start()
            Unit
        }
    }

    suspend fun pickDirectory(
        @Suppress("UNUSED_PARAMETER") window: NucleusWindow?,
        title: String? = null,
        initialDirectory: Path? = null,
        onFailure: (Throwable) -> Unit = {},
    ): Path? = runDialog(
        mode = "dir",
        title = title,
        initialDirectory = initialDirectory?.takeIf { it.isDirectory() },
        suggestedName = null,
        extensions = emptyList(),
        onFailure = onFailure,
    ).firstOrNull()

    suspend fun pickSingleFile(
        @Suppress("UNUSED_PARAMETER") window: NucleusWindow?,
        title: String? = null,
        extensions: Set<String>? = null,
        initialDirectory: Path? = null,
    ): Path? = runDialog(
        mode = "single",
        title = title,
        initialDirectory = initialDirectory?.takeIf { it.isDirectory() },
        suggestedName = null,
        extensions = normalizeExtensions(extensions),
    ).firstOrNull()

    suspend fun pickMultipleFiles(
        @Suppress("UNUSED_PARAMETER") window: NucleusWindow?,
        title: String? = null,
        extensions: Set<String>? = null,
        initialDirectory: Path? = null,
    ): List<Path> = runDialog(
        mode = "multi",
        title = title,
        initialDirectory = initialDirectory?.takeIf { it.isDirectory() },
        suggestedName = null,
        extensions = normalizeExtensions(extensions),
    )

    suspend fun saveFile(
        @Suppress("UNUSED_PARAMETER") window: NucleusWindow?,
        suggestedName: String,
        extension: String? = null,
        title: String? = null,
        initialDirectory: Path? = null,
    ): Path? {
        val normalizedExts = normalizeExtensions(extension?.let(::setOf))
        val targetName = suggestedFileNameWithExtension(suggestedName, normalizedExts.firstOrNull())
        val chosen = runDialog(
            mode = "save",
            title = title,
            initialDirectory = initialDirectory?.takeIf { it.isDirectory() },
            suggestedName = targetName,
            extensions = normalizedExts,
        ).firstOrNull() ?: return null
        return ensureExtension(chosen, normalizedExts.firstOrNull())
    }

    internal fun normalizeExtensions(extensions: Set<String>?): List<String> =
        extensions.orEmpty()
            .map { it.trim().removePrefix(".").lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()

    internal fun ensureExtension(path: Path, extension: String?): Path {
        val ext = extension?.trim()?.removePrefix(".")?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
            ?: return path
        val fileName = path.fileName?.toString() ?: return path
        if (fileName.endsWith(".$ext", ignoreCase = true)) return path
        return path.resolveSibling("$fileName.$ext")
    }

    internal fun suggestedFileNameWithExtension(suggestedName: String, extension: String?): String {
        val base = suggestedName.trim().ifBlank { "file" }
        val ext = extension?.trim()?.removePrefix(".")?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
            ?: return base
        return if (base.endsWith(".$ext", ignoreCase = true)) base else "$base.$ext"
    }

    internal fun parseDialogOutput(stdout: String, multi: Boolean): List<Path> {
        val parsed = stdout.removePrefix("\uFEFF")
            .lineSequence()
            .map { it.trimEnd('\r', '\n') }
            .filter { it.isNotBlank() }
            .mapNotNull { line -> runCatching { Path.of(line).toAbsolutePath().normalize() }.getOrNull() }
            .toList()
        return if (multi) parsed else parsed.take(1)
    }

    internal fun parseDirectoryOutput(stdout: String): Path? {
        val line = stdout.removePrefix("\uFEFF").trimEnd('\r', '\n')
        if (line.isBlank()) return null
        val selected = runCatching { Path.of(line).normalize() }.getOrNull()
        if ('\r' in line || '\n' in line || selected == null || !selected.isAbsolute || !selected.isDirectory()) {
            throw IOException("The folder picker did not return an accessible directory")
        }
        return selected
    }

    internal fun buildMacDialogCommand(
        mode: String,
        title: String?,
        initialDirectory: Path?,
        suggestedName: String?,
        extensions: List<String>,
    ): List<String> = buildList {
        add("osascript")
        add("-e")
        if (mode == "dir") {
            add(macFolderAppleScript)
            add("--")
            add(title.orEmpty())
            add(initialDirectory?.toAbsolutePath()?.normalize()?.toString().orEmpty())
            return@buildList
        }
        add(macDialogAppleScript)
        add("--")
        add(mode)
        add(title.orEmpty())
        add(initialDirectory?.toAbsolutePath()?.normalize()?.toString().orEmpty())
        add(suggestedName.orEmpty())
        addAll(extensions)
    }

    internal fun buildWindowsDialogEnv(
        mode: String,
        title: String?,
        initialDirectory: Path?,
        suggestedName: String?,
        extensions: List<String>,
    ): Map<String, String> = mapOf(
        "DLC_DIALOG_MODE" to mode,
        "DLC_DIALOG_TITLE" to title.orEmpty(),
        "DLC_DIALOG_DIR" to initialDirectory?.toAbsolutePath()?.normalize()?.toString().orEmpty(),
        "DLC_DIALOG_NAME" to suggestedName.orEmpty(),
        "DLC_DIALOG_EXTS" to extensions.joinToString(";"),
    )

    internal fun buildZenityCommand(
        mode: String,
        title: String?,
        initialDirectory: Path?,
        suggestedName: String?,
        extensions: List<String>,
    ): List<String> = buildList {
        add("zenity")
        add("--file-selection")
        when (mode) {
            "dir" -> add("--directory")
            "multi" -> {
                add("--multiple")
                add("--separator=\n")
            }
            "save" -> {
                add("--save")
                add("--confirm-overwrite")
            }
        }
        if (!title.isNullOrBlank()) {
            add("--title=$title")
        }
        val normalizedDir = initialDirectory?.toAbsolutePath()?.normalize()
        when {
            mode == "save" && normalizedDir != null && !suggestedName.isNullOrBlank() ->
                add("--filename=${normalizedDir.resolve(suggestedName)}")
            mode == "save" && !suggestedName.isNullOrBlank() ->
                add("--filename=$suggestedName")
            normalizedDir != null ->
                add("--filename=$normalizedDir/")
        }
        if (mode != "dir" && extensions.isNotEmpty()) {
            val patterns = extensions.joinToString(" ") { "*.$it" }
            add("--file-filter=Supported Files | $patterns")
            add("--file-filter=All Files | *")
        }
    }

    internal fun buildKdialogCommand(
        mode: String,
        title: String?,
        initialDirectory: Path?,
        suggestedName: String?,
        extensions: List<String>,
    ): List<String> = buildList {
        add("kdialog")
        val normalizedDir = initialDirectory?.toAbsolutePath()?.normalize()
        val filter = extensions.takeIf { mode != "dir" && it.isNotEmpty() }
            ?.joinToString(" ") { "*.$it" }
        when (mode) {
            "dir" -> {
                add("--getexistingdirectory")
                add(normalizedDir?.toString() ?: ".")
            }
            "multi" -> {
                add("--getopenfilename")
                add("--multiple")
                add("--separate-output")
                add(normalizedDir?.toString() ?: ".")
                if (filter != null) add(filter)
            }
            "save" -> {
                add("--getsavefilename")
                val target = when {
                    normalizedDir != null && !suggestedName.isNullOrBlank() -> normalizedDir.resolve(suggestedName).toString()
                    !suggestedName.isNullOrBlank() -> suggestedName
                    normalizedDir != null -> normalizedDir.toString()
                    else -> "."
                }
                add(target)
                if (filter != null) add(filter)
            }
            else -> {
                add("--getopenfilename")
                add(normalizedDir?.toString() ?: ".")
                if (filter != null) add(filter)
            }
        }
        if (!title.isNullOrBlank()) {
            add("--title")
            add(title)
        }
    }

    private suspend fun runDialog(
        mode: String,
        title: String?,
        initialDirectory: Path?,
        suggestedName: String?,
        extensions: List<String>,
        onFailure: (Throwable) -> Unit = {},
    ): List<Path> = try {
        withContext(Dispatchers.IO) {
            val stdout = when (currentOs) {
                DesktopOs.MACOS -> executeDialogCommand(
                    buildMacDialogCommand(mode, title, initialDirectory, suggestedName, extensions),
                )
                DesktopOs.WINDOWS -> executeDialogCommand(
                    listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-STA", "-Command", windowsDialogScript),
                    buildWindowsDialogEnv(mode, title, initialDirectory, suggestedName, extensions),
                )
                DesktopOs.LINUX -> try {
                    executeDialogCommand(buildZenityCommand(mode, title, initialDirectory, suggestedName, extensions))
                } catch (_: IOException) {
                    executeDialogCommand(buildKdialogCommand(mode, title, initialDirectory, suggestedName, extensions))
                }
                DesktopOs.OTHER -> throw IOException("Folder picker unavailable")
            }
            if (mode == "dir") listOfNotNull(parseDirectoryOutput(stdout))
            else parseDialogOutput(stdout, mode == "multi")
        }
    } catch (error: IOException) {
        onFailure(error)
        emptyList()
    }

    private fun executeDialogCommand(
        command: List<String>,
        env: Map<String, String> = emptyMap(),
    ): String = try {
        val builder = ProcessBuilder(command)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
        if (env.isNotEmpty()) {
            builder.environment().putAll(env)
        }
        val process = builder.start()
        val stdout = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exitCode = process.waitFor()
        when {
            exitCode == 0 -> stdout
            currentOs == DesktopOs.LINUX && exitCode == 1 -> ""
            else -> throw IOException("Folder picker failed with status $exitCode")
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        ""
    }
}
