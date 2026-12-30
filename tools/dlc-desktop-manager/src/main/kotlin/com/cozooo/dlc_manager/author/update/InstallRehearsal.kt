package com.cozooo.dlc_manager.author.update

import com.cozooo.dlc_manager.client.helper.DlcFileOpsHelperClient
import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateVersion
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.io.File
import java.io.IOException
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.io.path.invariantSeparatorsPathString

internal class RehearsalFailure(details: String) : IOException(details)

internal object InstallRehearsal {
    const val ARGUMENT = "--rehearse-update"
    private const val WORK = "DLC_AUTHOR_REHEARSAL"
    private const val DEFAULT_DLC = "1.0.0"

    fun run(
        baseline: Path,
        archive: Path,
        onInstalled: (Path) -> Unit = {},
        progress: (String) -> Unit,
    ): String {
        checkAuthorTask()
        progress("update.dc")
        val pkg = readPackage(archive)
        if (requiresExternalActions(pkg.manifest)) return "external"
        require('+' !in pkg.manifest.version?.version.orEmpty()) { "The installer reserves '+' in rollback targets" }
        require(Files.isDirectory(baseline, NOFOLLOW_LINKS))
        val work = Files.createTempDirectory(baseline.parent, "rehearsal-").toRealPath()
        Files.move(baseline, work.resolve("game"))
        Files.copy(archive, work.resolve("input.zip"))
        val log = work.resolve("installer.log")
        val builder = ProcessBuilder(command() + ARGUMENT)
            .directory(work.toFile())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
        builder.environment().apply {
            keys.removeIf { it.startsWith("GIT_") || it in setOf("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS") }
            put(WORK, work.toString())
        }
        checkAuthorTask()
        val child = builder.start()
        try {
            if (!child.waitFor(10, TimeUnit.MINUTES)) throw RehearsalFailure("Installation rehearsal timed out")
            if (child.exitValue() != 0 || !Files.isRegularFile(work.resolve("passed"), NOFOLLOW_LINKS)) {
                val diagnostic = Files.newInputStream(log).use { it.readNBytes(4096).decodeToString().trim() }
                throw RehearsalFailure("Installation rehearsal failed: $diagnostic")
            }
            onInstalled(work.resolve("game"))
            return "passed"
        } finally {
            if (child.isAlive) {
                child.destroyForcibly()
                child.waitFor(5, TimeUnit.SECONDS)
            }
        }
    }

    private fun command(): List<String> {
        if (System.getProperty("org.graalvm.nativeimage.imagecode") != null ||
            !System.getProperty("jpackage.app-path").isNullOrBlank()
        ) {
            return listOf(ProcessHandle.current().info().command().orElseThrow())
        }
        val java = Path.of(System.getProperty("java.home"), "bin", if (File.separatorChar == '\\') "java.exe" else "java")
        val classpath = linkedSetOf<Path>()
        System.getProperty("java.class.path").split(File.pathSeparatorChar).filter(String::isNotBlank)
            .mapTo(classpath) { Path.of(it).toAbsolutePath() }
        generateSequence(InstallRehearsal::class.java.classLoader) { it.parent }
            .filterIsInstance<URLClassLoader>().forEach { loader ->
                loader.getURLs().filter { it.protocol == "file" }.mapTo(classpath) { Path.of(it.toURI()).toAbsolutePath() }
            }
        return listOf(java.toString(), "-cp", classpath.joinToString(File.pathSeparator), "com.cozooo.dlc_manager.app.MainKt")
    }

    private fun readPackage(archive: Path): DlcUpdatePackage {
        val pkg = requireNotNull(DlcUpdatePackage.fromZip(archive)) { "Cannot read update.dc" }
        require(pkg.manifest.unknownParameters.isEmpty()) { "Unknown update parameters" }
        val version = requireNotNull(pkg.manifest.version)
        val source = requireNotNull(version.version)
        val target = requireNotNull(version.versionNew)
        require(UpdateManifestWriter.validVersion(source) && UpdateManifestWriter.validVersion(target) && source != target) {
            "Invalid modpack version transition"
        }
        val ops = requireNotNull(pkg.manifest.fileOps)
        require(ops.paths().all(UpdateManifestWriter::included) && ops.add.all { (name, entry) -> name == entry.appliedTarget }) {
            "Unsupported installation path"
        }
        ZipFile(archive.toFile()).use { zip ->
            val remaining = ops.add.keys.toMutableSet().apply { add("update.dc") }
            zip.entries().asSequence().forEach { require(remaining.remove(it.name)) { "Unexpected ZIP entry: ${it.name}" } }
            require(remaining.isEmpty()) { "Missing ZIP entry: ${remaining.first()}" }
        }
        return pkg
    }

    private fun DlcUpdateManifest.FileOps.paths() =
        del + add.keys + move.keys + move.values + modify.map { requireNotNull(it.targetPath) }

    private fun requiresExternalActions(manifest: DlcUpdateManifest): Boolean {
        val updates = manifest.updateOps
        if (manifest.isUpdateDLCM || updates.remote.isNotEmpty() || updates.required.isNotEmpty() || updates.preset.isNotEmpty()) {
            return true
        }
        val external = setOf("remote", "required", "preset")
        return requireNotNull(manifest.fileOps).paths().any {
            it.lowercase().removePrefix("dlc/").substringBefore('/') in external
        }
    }

    fun runChild() {
        val work = Path.of(requireNotNull(System.getenv(WORK))).toRealPath()
        require(work.fileName.toString().startsWith("rehearsal-"))
        val game = work.resolve("game")
        require(Files.isDirectory(game, NOFOLLOW_LINKS))
        val home = Files.createDirectory(work.resolve("user"))
        System.setProperty("dlc_manager.user.dir", home.toString())
        System.setProperty("user.home", home.toString())
        val archive = work.resolve("input.zip")
        val pkg = readPackage(archive)
        require(!requiresExternalActions(pkg.manifest))
        val version = requireNotNull(pkg.manifest.version)
        DlcPlatformServices.setProvider(object : DlcPlatformServices.Provider by DlcPlatformServices.get() {
            override fun gameDir(): Path = game
            override fun configDir(): Path = game.resolve("config")
            override fun isDedicatedServer(): Boolean = version.platform == "server"
        })
        DlcConfig.setDlcRoot("DLC")
        DlcFileOpsHelperClient.requireImmediateOperations(true)
        val dlc = game.resolve("DLC")
        val source = requireNotNull(version.version)
        val target = requireNotNull(version.versionNew)
        val before = snapshot(game)
        DlcUpdateVersion(source).save(dlc)
        val validation = DlcUpdateService.validateImportPackage(archive)
        check(validation.isValid) { "Installer rejected package: $validation" }

        fun apply(): Map<String, String> {
            val result = DlcUpdateService.applyUpdate(pkg, DlcUpdateVersion.load(dlc), false)
            check(result.isSuccess && !result.isHelperScheduled && !result.isPendingUpdate) {
                "Install failed: ${result.message} ${result.missingPaths.take(8)}"
            }
            val updated = DlcUpdateVersion.load(dlc)
            check(updated.version == target) { "Incorrect installed version" }
            val meta = DlcUpdateService.loadMetaForVersion(target, DEFAULT_DLC)
            check(meta != null && meta.versionOld == source && meta.versionNew == target) { "Missing backup metadata" }
            return snapshot(game)
        }

        val after = apply()
        checkEffects(pkg, before, after)
        // rollbackTo 会把单独的版本号当成 DLC 版本。
        val rollback = DlcUpdateService.rollbackTo("$source+$DEFAULT_DLC")
        check(rollback.isSuccess) { "Rollback failed: ${rollback.message}" }
        val restored = DlcUpdateVersion.load(dlc)
        check(restored.version == source) { "Incorrect version after rollback" }
        check(snapshot(game) == before) { "Rollback did not restore baseline files" }
        check(apply() == after) { "Reinstall produced different files" }
        Files.createFile(work.resolve("passed"))
    }

    private fun snapshot(game: Path): Map<String, String> = buildMap {
        Files.walk(game).use { entries ->
            entries.forEach { path ->
                require(!Files.isSymbolicLink(path)) { "Symbolic link in rehearsal: $path" }
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return@forEach
                val relative = game.relativize(path).invariantSeparatorsPathString
                if (relative != "config/dlc_manager/version.dc" && !relative.startsWith("DLC/tmp/")) {
                    put(relative, path.sha256())
                }
            }
        }
    }

    private fun checkEffects(pkg: DlcUpdatePackage, before: Map<String, String>, after: Map<String, String>) {
        val ops = requireNotNull(pkg.manifest.fileOps)
        ZipFile(pkg.archivePath.toFile()).use { zip ->
            for ((path, entry) in ops.add) {
                val keep = entry.overrideMode == DlcUpdateManifest.OverrideMode.NONE ||
                    entry.overrideMode == DlcUpdateManifest.OverrideMode.FALSE
                val expected = before[path]?.takeIf { keep } ?: zip.getInputStream(zip.getEntry(path)).use { it.copyAndHash() }
                check(after[path] == expected) { "Unexpected installed file: $path" }
            }
        }
        for (path in ops.del) check(path !in after) { "File not removed: $path" }
        for ((from, to) in ops.move) {
            check(from !in after && before[from] != null && after[to] == before[from]) { "File not moved: $from" }
        }
        for (op in ops.modify) {
            val path = requireNotNull(op.targetPath)
            check(after[path] != before[path]) { "No change after modification: $path" }
        }
    }
}
