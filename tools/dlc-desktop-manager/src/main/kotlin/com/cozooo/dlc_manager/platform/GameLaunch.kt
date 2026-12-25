package com.cozooo.dlc_manager.platform

import java.nio.file.Path

internal object GameLaunch {
    private val directoryFlags = setOf("--gamedir", "--game-dir", "--game-directory")

    fun directory(args: Array<String>, cwd: Path = Path.of("").toAbsolutePath()): Path? {
        val index = args.indexOfFirst { it.substringBefore('=').lowercase() in directoryFlags }
        val argument = if (index >= 0) {
            val flag = args[index]
            if ('=' in flag) flag.substringAfter('=') else args.getOrNull(index + 1) ?: return null
        } else {
            args.firstOrNull()?.takeUnless { it.startsWith('-') }
        }
        if (argument != null && argument.isBlank()) return null
        return runCatching {
            val root = LauncherLibrary.checkedPath((argument?.let(cwd::resolve) ?: cwd).normalize())
            if (LauncherLibrary.isGameDirectory(root)) return root
            if (argument == null && root == Path.of(System.getProperty("user.home", "."))) return null
            sequenceOf(".minecraft", "minecraft")
                .map { LauncherLibrary.checkedPath(root.resolve(it)) }
                .firstOrNull { LauncherLibrary.isGameDirectory(it) }
        }.getOrNull()
    }
}
