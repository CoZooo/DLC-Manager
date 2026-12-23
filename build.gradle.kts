import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import dev.kikugie.stonecutter.build.StonecutterBuildExtension
import gg.meza.stonecraft.extension.ModSettingsExtension
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import net.fabricmc.loom.api.LoomGradleExtensionAPI
import net.fabricmc.loom.task.RemapJarTask
import me.modmuss50.mpp.ModPublishExtension
import me.modmuss50.mpp.ReleaseType
import me.modmuss50.mpp.platforms.curseforge.CurseforgeOptions
import me.modmuss50.mpp.platforms.modrinth.ModrinthOptions
import org.gradle.api.Project
import org.gradle.api.artifacts.repositories.MavenArtifactRepository
import org.gradle.api.file.FileCollection
import org.gradle.api.provider.Provider
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService
import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.Delete
import org.gradle.api.tasks.GradleBuild
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider
import org.gradle.api.tasks.compile.JavaCompile
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion as KotlinApi
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.gradle.language.jvm.tasks.ProcessResources
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.Properties

val DLC_MOD_ID = "dlc_manager"
val DLC_MOD_NAME = "DLC Manager"
val DLC_MOD_GROUP = "com.cozooo.dlc_manager"
val DLC_MOD_AUTHOR = "CoZooo"
val DLC_MOD_DESCRIPTION = "Manage optional DLC content (mods, resource packs, data packs) in-game."

buildscript {
    repositories {
        maven("https://maven.minecraftforge.net/")
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        classpath("net.minecraftforge.gradle:ForgeGradle:6.0.54")
        classpath("org.ow2.asm:asm:9.10.1")
    }
}

plugins {
    id("gg.meza.stonecraft") apply false
    id("dev.architectury.loom") apply false
    id("com.gradleup.shadow")
    id("org.jetbrains.kotlin.jvm") apply false
    id("maven-publish")
    base
}

abstract class DlcTestExecutionService : BuildService<BuildServiceParameters.None>

class StonecraftProcessResourcesCleanupAction(
    private val resourcesMainDir: File,
    private val removeFabricGametest: Boolean,
) : org.gradle.api.Action<org.gradle.api.Task> {
    override fun execute(task: org.gradle.api.Task) {
        if (removeFabricGametest) {
            val fabricModJson = resourcesMainDir.resolve("fabric.mod.json")
            if (fabricModJson.isFile) {
                @Suppress("UNCHECKED_CAST")
                val json = JsonSlurper().parse(fabricModJson) as? MutableMap<String, Any?>
                @Suppress("UNCHECKED_CAST")
                val entrypoints = json?.get("entrypoints") as? MutableMap<String, Any?>
                if (entrypoints != null && entrypoints.remove("fabric-gametest") != null) {
                    fabricModJson.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(json)) + "\n")
                }
            }
        }
        if (resourcesMainDir.exists()) {
            resourcesMainDir.walkBottomUp()
                .filter { it.isDirectory && it.listFiles().isNullOrEmpty() }
                .forEach(File::delete)
        }
    }
}

object FtbControlRewardVoidClaimBridgePatcher {
    fun patch(classesDir: File) {
        val classFile = classesDir.resolve("com/cozooo/dlc_manager/compat/ftbquests/DlcControlReward.class")
        if (!classFile.isFile) {
            return
        }
        val original = classFile.readBytes()
        val reader = org.objectweb.asm.ClassReader(original)
        var internalName = "com/cozooo/dlc_manager/compat/ftbquests/DlcControlReward"
        var playerDescriptor: String? = null
        var hasBoolClaim = false
        var hasVoidClaim = false
        reader.accept(
            object : org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                override fun visit(
                    version: Int,
                    access: Int,
                    name: String,
                    signature: String?,
                    superName: String?,
                    interfaces: Array<out String>?,
                ) {
                    internalName = name
                }

                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): org.objectweb.asm.MethodVisitor? {
                    if (name == "claim") {
                        if (descriptor.startsWith("(L") && descriptor.endsWith(";Z)Z")) {
                            hasBoolClaim = true
                            playerDescriptor = descriptor.substring(1, descriptor.length - 3)
                        } else if (descriptor.startsWith("(L") && descriptor.endsWith(";Z)V")) {
                            hasVoidClaim = true
                        }
                    }
                    return null
                }
            },
            org.objectweb.asm.ClassReader.SKIP_CODE or
                org.objectweb.asm.ClassReader.SKIP_DEBUG or
                org.objectweb.asm.ClassReader.SKIP_FRAMES,
        )
        val resolvedPlayerDesc = playerDescriptor ?: return
        if (!hasBoolClaim || hasVoidClaim) {
            return
        }
        val boolDescriptor = "($resolvedPlayerDesc" + "Z)Z"
        val voidDescriptor = "($resolvedPlayerDesc" + "Z)V"
        val writer = org.objectweb.asm.ClassWriter(reader, 0)
        val visitor = object : org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9, writer) {
            override fun visitEnd() {
                val mv = super.visitMethod(
                    org.objectweb.asm.Opcodes.ACC_PUBLIC or
                        org.objectweb.asm.Opcodes.ACC_SYNTHETIC or
                        org.objectweb.asm.Opcodes.ACC_BRIDGE,
                    "claim",
                    voidDescriptor,
                    null,
                    null,
                )
                if (mv != null) {
                    mv.visitCode()
                    mv.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD, 0)
                    mv.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD, 1)
                    mv.visitVarInsn(org.objectweb.asm.Opcodes.ILOAD, 2)
                    mv.visitMethodInsn(
                        org.objectweb.asm.Opcodes.INVOKEVIRTUAL,
                        internalName,
                        "claim",
                        boolDescriptor,
                        false,
                    )
                    mv.visitInsn(org.objectweb.asm.Opcodes.POP)
                    mv.visitInsn(org.objectweb.asm.Opcodes.RETURN)
                    mv.visitMaxs(3, 3)
                    mv.visitEnd()
                }
                super.visitEnd()
            }
        }
        reader.accept(visitor, 0)
        classFile.writeBytes(writer.toByteArray())
    }
}

fun discoverStoneNodes(root: File): List<String> =
    root.resolve("versions")
        .listFiles { file -> file.isDirectory && file.resolve("gradle.properties").isFile }
        ?.map { it.name }
        ?.sorted()
        ?: emptyList()

val stoneNodes = discoverStoneNodes(rootDir)

val dlcFixedModProperties = mapOf(
    "mod_id" to DLC_MOD_ID,
    "mod_name" to DLC_MOD_NAME,
    "mod_group" to DLC_MOD_GROUP,
    "mod_author" to DLC_MOD_AUTHOR,
    "mod_description" to DLC_MOD_DESCRIPTION,
    "mod.id" to DLC_MOD_ID,
    "mod.name" to DLC_MOD_NAME,
    "mod.group" to DLC_MOD_GROUP,
    "mod.author" to DLC_MOD_AUTHOR,
    "mod.version" to prop("mod_version"),
    "mod.description" to DLC_MOD_DESCRIPTION,
)

dlcFixedModProperties.forEach { (key, value) ->
    extensions.extraProperties[key] = value
}

apply(plugin = "gg.meza.stonecraft")

fun stoneNodeLoader(nodeName: String): String =
    nodeName.substringAfterLast("-")

fun stoneNodeMinecraftVersion(nodeName: String): String =
    nodeName.substringBeforeLast("-")

fun Project.prop(name: String): String =
    findProperty(name)?.toString()
        ?: rootProject.findProperty(name)?.toString()
        ?: dlcFixedModProperties[name]
        ?: error("Missing Gradle property: $name")

fun Project.optionalProp(name: String): String? =
    findProperty(name)?.toString() ?: rootProject.findProperty(name)?.toString()

fun Project.booleanProp(name: String, fallback: Boolean = false): Boolean =
    optionalProp(name)?.toBoolean() ?: fallback

fun String?.asPublishValue(): String? {
    val value = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (value.length >= 2) {
        val quote = value.first()
        if ((quote == '"' || quote == '\'') && value.last() == quote) {
            return value.substring(1, value.length - 1).trim().takeIf { it.isNotEmpty() }
        }
    }
    return value
}

fun Project.publishEnv(name: String): String? =
    providers.environmentVariable(name).orNull.asPublishValue()
        ?: optionalProp(name).asPublishValue()
        ?: optionalProp(name.lowercase()).asPublishValue()

fun Project.modPublishPlatform(): String =
    (optionalProp("mod_publish_platform") ?: "all")
        .trim()
        .lowercase()
        .also { requested ->
            require(requested in setOf("all", "modrinth", "curseforge")) {
                "Unsupported mod_publish_platform: $requested. Use modrinth, curseforge, or all."
            }
        }

fun Project.selectedModPublishPlatforms(): Set<String> =
    when (val selected = modPublishPlatform()) {
        "all" -> setOf("modrinth", "curseforge")
        else -> setOf(selected)
    }

fun Project.modPublishReleaseType(): ReleaseType {
    val version = prop("mod_version").lowercase()
    val suffixStart = version.indexOfFirst { it != '.' && !it.isDigit() }
    val suffix = if (suffixStart < 0) "" else version.substring(suffixStart).trimStart('-', '_', '.')
    val type = when {
        suffix.isBlank() || suffix.startsWith("hotfix") || suffix.startsWith("fix") -> "stable"
        suffix.startsWith("beta") || suffix.startsWith("rc") -> "beta"
        suffix.startsWith("alpha") || suffix.startsWith("build") || suffix.startsWith("nightly") -> "alpha"
        else -> "stable"
    }
    return ReleaseType.of(type)
}

fun Project.modPublishChangelog(): String =
    optionalProp("mod_publish_changelog")
        ?: publishEnv("MOD_PUBLISH_CHANGELOG")
        ?: readVersionChangelog(prop("mod_version"))

fun Project.readVersionChangelog(version: String): String {
    val changelogDir = rootProject.file("website/changelog/$version")
    val englishFile = changelogDir.resolve("en_us.md")
    val chineseFile = changelogDir.resolve("zh_cn.md")
    require(englishFile.isFile && chineseFile.isFile) {
        "Missing website changelog for version $version." +
            " Or set -Pmod_publish_changelog=..."
    }
    val english = englishFile.readText().trim()
    val chinese = chineseFile.readText().trim()
    require(english.isNotBlank()) { "Website changelog ${englishFile.path} is empty." }
    require(chinese.isNotBlank()) { "Website changelog ${chineseFile.path} is empty." }
    return normalizePublishChangelogHeadings(english) +
        "\n\n---\n\n" +
        normalizePublishChangelogHeadings(chinese)
}

fun normalizePublishChangelogHeadings(changelog: String): String =
    changelog
        .lineSequence()
        .map { line ->
            val match = Regex("""^(#{3,6})([ \t]+.+)$""").matchEntire(line)
            if (match == null) {
                line
            } else {
                "#".repeat(match.groupValues[1].length - 2) + match.groupValues[2]
            }
        }
        .joinToString("\n")

fun modPublishLoaderName(loaderName: String): String =
    when (loaderName) {
        "neoforge" -> "neoforge"
        else -> loaderName
    }

fun modPublishLoaderDisplayName(loaderName: String): String =
    when (loaderName) {
        "fabric" -> "Fabric"
        "forge" -> "Forge"
        "neoforge" -> "NeoForge"
        else -> loaderName.replaceFirstChar { it.uppercase() }
    }

fun Project.modPublishDisplayName(loaderName: String, minecraftVersion: String): String =
    "${prop("mod_version")} (${modPublishLoaderDisplayName(loaderName)} $minecraftVersion)"

fun expectedModPublishDependencies(loaderName: String): List<String> =
    when (loaderName) {
        "fabric" -> listOf("architectury-api", "fabric-language-kotlin", "apricityui")
        "forge", "neoforge" -> listOf("architectury-api", "kotlin-for-forge", "apricityui")
        else -> emptyList()
    }

fun resolveApricityUiModrinthVersion(version: String, loaderName: String, minecraftVersion: String): String {
    val liteVersion = if (version.endsWith("-lite")) version else "$version-lite"
    val loaders = URLEncoder.encode(JsonOutput.toJson(listOf(loaderName)), Charsets.UTF_8)
    val gameVersions = URLEncoder.encode(JsonOutput.toJson(listOf(minecraftVersion)), Charsets.UTF_8)
    val url = URI.create(
        "https://api.modrinth.com/v2/project/apricityui/version" +
            "?loaders=$loaders&game_versions=$gameVersions&include_changelog=false"
    ).toURL()
    val connection = url.openConnection().apply {
        connectTimeout = 10_000
        readTimeout = 15_000
        setRequestProperty("User-Agent", "CoZooo/DLC-Manager (https://github.com/CoZooo/DLC-Manager)")
    }
    val target = "ApricityUI $liteVersion ($loaderName $minecraftVersion)"
    val versions = try {
        connection.getInputStream().bufferedReader().use { JsonSlurper().parse(it) as List<*> }
    } catch (e: IOException) {
        throw IllegalStateException("Failed to query Modrinth for $target: ${e.message}", e)
    }
    val matches = versions.filterIsInstance<Map<*, *>>().filter { it["version_number"] == liteVersion }
    return checkNotNull(matches.singleOrNull()?.get("id") as? String) {
        "Expected one Modrinth release for $target, found ${matches.size}. Check apricity_ui_version."
    }
}

fun normalizeModLoaders(vararg loaders: String): List<String> =
    loaders
        .asSequence()
        .filter(String::isNotBlank)
        .map(String::lowercase)
        .distinct()
        .toList()

fun Project.configureLocalDevMods(loaderName: String, minecraftVersion: String) {
    fun devModTree(dir: File) = fileTree(dir) {
        include("**/*.jar")
    }

    val rootRunDir = rootProject.file("run/$loaderName/$minecraftVersion")
    val sharedDevModsDir = rootRunDir.resolve("devmods")
    val clientDevModsDir = rootRunDir.resolve("client/devmods")
    val serverDevModsDir = rootRunDir.resolve("server/devmods")
    listOf(sharedDevModsDir, clientDevModsDir, serverDevModsDir).forEach(File::mkdirs)

    val sharedDevModJars = files(devModTree(sharedDevModsDir))
    val clientDevModJars = files(devModTree(clientDevModsDir))
    val serverDevModJars = files(devModTree(serverDevModsDir))
    val devModJars = files(sharedDevModJars, clientDevModJars, serverDevModJars)

    fun isDevModArtifact(file: File, devModFiles: FileCollection): Boolean =
        devModFiles.files.any { devModFile ->
            val fileName = devModFile.name
            val baseName = fileName.removeSuffix(".jar")
            file.absolutePath == devModFile.absolutePath || file.name == fileName || file.name.contains(baseName)
        }

    val localRuntimeConfig = configurations.findByName("modLocalRuntime")
    if (localRuntimeConfig != null) {
        dependencies.add(localRuntimeConfig.name, devModJars)
    } else {
        configurations.findByName("modRuntimeOnly")?.let { runtimeConfig ->
            dependencies.add(runtimeConfig.name, devModJars)
        }
    }

    tasks.matching { it.name == "runClient" }.configureEach {
        if (this is JavaExec) {
            classpath = classpath.filter { file -> !isDevModArtifact(file, serverDevModJars) }
        }
    }
    tasks.matching { it.name == "runServer" }.configureEach {
        if (this is JavaExec) {
            classpath = classpath.filter { file -> !isDevModArtifact(file, clientDevModJars) }
        }
    }
}

repositories {
    mavenCentral()
}

if (!rootProject.extensions.extraProperties.has("dlcRootBuildTasksConfigured")) {
    rootProject.extensions.extraProperties.set("dlcRootBuildTasksConfigured", true)
    rootProject.run {
    val maxConcurrentTestTasks = (optionalProp("dlc_test_max_concurrent")?.toIntOrNull() ?: 1).coerceAtLeast(1)
    val testExecutionService = gradle.sharedServices.registerIfAbsent(
        "dlcTestExecutionService",
        DlcTestExecutionService::class.java
    ) {
        maxParallelUsages.set(maxConcurrentTestTasks)
    }
    extensions.extraProperties.set("dlcTestExecutionService", testExecutionService)
    tasks.withType<GradleBuild>().configureEach {
        startParameter.projectProperties.putAll(gradle.startParameter.projectProperties)
    }

    tasks.matching { it.name == "check" }.configureEach {
        dependsOn(stoneNodes.map { ":$it:check" })
    }

    tasks.matching { it.name == "build" }.configureEach {
        dependsOn(stoneNodes.map { ":$it:remapJar" })
    }

    if (tasks.findByName("test") == null) {
        tasks.register("test") {
            group = "verification"
            description = "Run all tests."
            dependsOn(stoneNodes.map { ":$it:test" })
        }
    } else {
        tasks.named("test") {
            dependsOn(stoneNodes.map { ":$it:test" })
        }
    }

    tasks.named("test") {
        dependsOn(gradle.includedBuild("dlcBootstrap").task(":test"))
    }

    tasks.matching { it.name == "prepareKotlinBuildScriptModel" }.configureEach {
        dependsOn(
            gradle.includedBuild("dlcBootstrap").task(":prepareIdeSources"),
            gradle.includedBuild("dlcJavafxManager").task(":syncReusedCommonJava"),
            gradle.includedBuild("dlcDesktopManager").task(":syncSharedKotlin"),
        )
    }

    fun registerIncludedBuildTask(name: String, groupName: String, descriptionText: String, buildName: String, taskPath: String) {
        tasks.register(name) {
            group = groupName
            description = descriptionText
            dependsOn(gradle.includedBuild(buildName).task(taskPath))
        }
    }

    tasks.register<GradleBuild>("helperBuild") {
        group = "build"
        description = "Build helper library."
        dir = file("tools/file-ops-helper")
        tasks = listOf("build")
    }
    tasks.register<GradleBuild>("helperCheck") {
        group = "verification"
        description = "Compile-check helper library."
        dir = file("tools/file-ops-helper")
        tasks = listOf("check")
    }
    tasks.register<GradleBuild>("helperClean") {
        group = "build"
        description = "Clean helper library outputs."
        dir = file("tools/file-ops-helper")
        tasks = listOf("clean")
    }
    tasks.register<GradleBuild>("helperPublish") {
        group = "publishing"
        description = "Publish helper library to Maven Central Portal."
        dir = file("tools/file-ops-helper")
        tasks = listOf("publishToMavenCentral")
    }
    tasks.register("helperPublishCentral") {
        group = "publishing"
        description = "Publish helper library to Maven Central Portal."
        dependsOn("helperPublish")
    }

    registerIncludedBuildTask("javafxManagerBuild", "build", "Build the JavaFX DLC Manager desktop application.", "dlcJavafxManager", ":build")
    registerIncludedBuildTask("javafxManagerTest", "verification", "Run JavaFX DLC Manager tests.", "dlcJavafxManager", ":test")
    registerIncludedBuildTask("javafxManagerRun", "application", "Run the JavaFX DLC Manager desktop application.", "dlcJavafxManager", ":run")
    registerIncludedBuildTask("javafxManagerJarWin", "distribution", "Build the JavaFX DLC Manager runnable jar for Windows.", "dlcJavafxManager", ":jarWin")
    registerIncludedBuildTask("javafxManagerJarLinux", "distribution", "Build the JavaFX DLC Manager runnable jar for Linux x64.", "dlcJavafxManager", ":jarLinux")
    registerIncludedBuildTask("javafxManagerJarLinuxAarch64", "distribution", "Build the JavaFX DLC Manager runnable jar for Linux aarch64.", "dlcJavafxManager", ":jarLinuxAarch64")
    registerIncludedBuildTask("javafxManagerJarMacX64", "distribution", "Build the JavaFX DLC Manager runnable jar for macOS x64.", "dlcJavafxManager", ":jarMacX64")
    registerIncludedBuildTask("javafxManagerJarMacAarch64", "distribution", "Build the JavaFX DLC Manager runnable jar for macOS aarch64.", "dlcJavafxManager", ":jarMacAarch64")
    registerIncludedBuildTask("javafxManagerJarAll", "distribution", "Build the JavaFX DLC Manager runnable jars for all supported platforms.", "dlcJavafxManager", ":jarAll")
    registerIncludedBuildTask("javafxManagerInstaller", "distribution", "Build the JavaFX DLC Manager installer for the current platform.", "dlcJavafxManager", ":jpackageInstaller")
    registerIncludedBuildTask("javafxManagerInstallers", "distribution", "Build both JavaFX DLC Manager installer formats for the current platform.", "dlcJavafxManager", ":jpackageInstallers")
    registerIncludedBuildTask("javafxManagerNotarizedInstallers", "distribution", "Build, sign, and notarize both macOS JavaFX installer formats.", "dlcJavafxManager", ":notarizeInstallers")

    registerIncludedBuildTask("desktopManagerBuild", "build", "Build the Compose Desktop DLC Manager application.", "dlcDesktopManager", ":build")
    registerIncludedBuildTask("desktopManagerTest", "verification", "Run Compose Desktop DLC Manager tests.", "dlcDesktopManager", ":test")
    registerIncludedBuildTask("desktopManagerRun", "application", "Run the Compose Desktop DLC Manager application.", "dlcDesktopManager", ":run")
    registerIncludedBuildTask("desktopManagerRunRelease", "application", "Run the ProGuard-shrunk release Compose Desktop DLC Manager application.", "dlcDesktopManager", ":runRelease")
    registerIncludedBuildTask("desktopManagerDistributable", "distribution", "Build the ProGuard-shrunk Compose Desktop DLC Manager app bundle.", "dlcDesktopManager", ":createReleaseDistributable")
    registerIncludedBuildTask("desktopManagerInstaller", "distribution", "Build the ProGuard-shrunk Compose Desktop DLC Manager installer for the current platform.", "dlcDesktopManager", ":packageReleaseDistributionForCurrentOS")
    registerIncludedBuildTask("desktopManagerInstallers", "distribution", "Build ProGuard-shrunk Compose Desktop DLC Manager installers for the current platform.", "dlcDesktopManager", ":packageReleaseDistributionForCurrentOS")
    registerIncludedBuildTask("desktopManagerNotarizedInstallers", "distribution", "Build, sign, and notarize macOS Compose Desktop installer formats.", "dlcDesktopManager", ":notarizeInstallers")

    tasks.register("publishModPlatforms") {
        group = "publishing"
        description = "Validate the selected publishing platforms before uploading any mod artifact."
        dependsOn(":validateModPublishInputs")
        val selectedPlatforms = selectedModPublishPlatforms()
        val publishTasks = subprojects.filter { it.name in stoneNodes }.flatMap { node ->
            selectedPlatforms.map { platform ->
                when (platform) {
                    "modrinth" -> "${node.path}:publishModrinth"
                    "curseforge" -> "${node.path}:publishCurseforge"
                    else -> error("Unsupported publishing platform: $platform")
                }
            }
        }
        dependsOn(publishTasks)
    }
    tasks.register("validateModPublishInputs") {
        group = "verification"
        description = "Validate selected publishing platform metadata for all mod nodes."
        outputs.upToDateWhen { false }
        dependsOn(subprojects.filter { it.name in stoneNodes }.map { "${it.path}:validateModPublishInputs" })
    }
    }
}

if (stoneNodes.contains(project.name)) {
    val nodeName = project.name
    val loaderName = stoneNodeLoader(nodeName)
    val minecraftVersion = stoneNodeMinecraftVersion(nodeName)
    val kotlinEnabled = booleanProp("enable_kotlin", true)
    val kotlinExcludeJavaCompile = kotlinEnabled && booleanProp("kotlin_exclude_java_compile", false)
    val publishDryRun = booleanProp("mod_publish_dry_run", false) ||
        (publishEnv("MOD_PUBLISH_DRY_RUN")?.toBooleanStrictOrNull() ?: false)
    val publishPlatforms = selectedModPublishPlatforms()
    val modrinthToken = publishEnv("MODRINTH_TOKEN")
    val curseforgeToken = publishEnv("CURSEFORGE_TOKEN")
    val publishDependencySlugs = expectedModPublishDependencies(loaderName)
    val apricityUiVersion = prop("apricity_ui_version")
    val apricityUiModrinthVersion by lazy {
        resolveApricityUiModrinthVersion(apricityUiVersion, loaderName, minecraftVersion)
    }
    val modrinthDependencyVersions = providers.provider {
        publishDependencySlugs.associateWith { slug ->
            when (slug) {
                "architectury-api" -> "${prop("architectury_api_version")}+$loaderName"
                "fabric-language-kotlin" -> prop("fabric_language_kotlin_version")
                "kotlin-for-forge" -> prop("kotlin_for_forge_version")
                "apricityui" -> apricityUiModrinthVersion
                else -> error("No Modrinth version for dependency $slug on $nodeName.")
            }
        }
    }

    val nodeBuildDirName = if (kotlinEnabled) nodeName else "java-only/$nodeName"
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir(nodeBuildDirName))

    val javaVersion = prop("java_version").toInt()
    val javaToolchains = extensions.getByType<JavaToolchainService>()

    group = prop("mod_group")
    version = prop("mod_version")

    repositories {
        maven {
            name = "ApricityUI"
            url = uri("https://maven.sighs.cc/repository/maven-public/")
            content {
                includeGroup("com.sighs")
            }
        }
        maven {
            name = "Minecraft Libraries"
            url = uri("https://libraries.minecraft.net")
            content {
                includeGroup("org.lwjgl")
                includeGroup("com.mojang")
            }
        }
        maven {
            name = "ParchmentMC"
            url = uri("https://maven.parchmentmc.org")
            content {
                includeGroup("org.parchmentmc.data")
            }
        }
        maven {
            name = "Architectury"
            url = uri("https://maven.architectury.dev/")
            content {
                includeGroup("dev.architectury")
            }
        }
        maven {
            name = "Fabric"
            url = uri("https://maven.fabricmc.net/")
            content {
                includeGroup("net.fabricmc")
                includeGroup("net.fabricmc.fabric-api")
            }
        }
        maven {
            name = "Forge"
            url = uri("https://maven.minecraftforge.net/")
            content {
                includeGroup("net.minecraftforge")
                includeGroup("net.minecraftforge.gradle")
                includeGroup("cpw.mods")
            }
        }
        maven {
            name = "NeoForge"
            url = uri("https://maven.neoforged.net/releases/")
            content {
                includeGroupByRegex("net\\.neoforged(\\..*)?")
                includeGroup("cpw.mods")
                includeGroup("net.neoforged.gradle")
            }
        }
        if (kotlinEnabled) {
            maven {
                name = "Kotlin for Forge"
                url = uri("https://thedarkcolour.github.io/KotlinForForge/")
                content {
                    includeGroup("thedarkcolour")
                }
            }
        }
        maven {
            name = "Modrinth"
            url = uri("https://api.modrinth.com/maven")
            content {
                includeGroup("maven.modrinth")
            }
        }
        maven {
            name = "Terraformers"
            url = uri("https://maven.terraformersmc.com")
            content {
                includeGroup("com.terraformersmc")
            }
        }
        maven {
            name = "CurseMaven"
            url = uri("https://cursemaven.com")
            content {
                includeGroup("curse.maven")
            }
        }
        maven {
            name = "Latvian"
            url = uri("https://maven.latvian.dev/releases")
            content {
                includeGroup("dev.latvian.mods")
            }
        }
        maven {
            name = "FTB"
            url = uri("https://maven.ftb.dev/releases")
            content {
                includeGroup("dev.ftb.mods")
            }
        }
        mavenCentral()
    }
    repositories.withType<MavenArtifactRepository>().configureEach {
        when (url.toString().trimEnd('/')) {
            "https://libraries.minecraft.net" -> content {
                includeGroup("org.lwjgl")
                includeGroup("com.mojang")
            }
            "https://maven.parchmentmc.org" -> content {
                includeGroup("org.parchmentmc.data")
            }
            "https://maven.architectury.dev" -> content {
                includeGroup("dev.architectury")
            }
            "https://maven.fabricmc.net" -> content {
                includeGroup("net.fabricmc")
                includeGroup("net.fabricmc.fabric-api")
            }
            "https://maven.minecraftforge.net" -> content {
                includeGroup("net.minecraftforge")
                includeGroup("net.minecraftforge.gradle")
                includeGroup("cpw.mods")
            }
            "https://maven.neoforged.net/releases" -> content {
                includeGroupByRegex("net\\.neoforged(\\..*)?")
                includeGroup("cpw.mods")
                includeGroup("net.neoforged.gradle")
            }
            "https://thedarkcolour.github.io/KotlinForForge" -> content {
                includeGroup("thedarkcolour")
            }
            "https://api.modrinth.com/maven" -> content {
                includeGroup("maven.modrinth")
            }
            "https://maven.terraformersmc.com" -> content {
                includeGroup("com.terraformersmc")
            }
            "https://cursemaven.com" -> content {
                includeGroup("curse.maven")
            }
            "https://maven.latvian.dev/releases" -> content {
                includeGroup("dev.latvian.mods")
            }
            "https://maven.ftb.dev/releases" -> content {
                includeGroup("dev.ftb.mods")
            }
            "https://repo.maven.apache.org/maven2" -> content {
                excludeGroup("curse.maven")
                excludeGroup("dev.architectury")
                excludeGroup("dev.ftb.mods")
                excludeGroup("dev.latvian.mods")
                excludeGroup("maven.modrinth")
                excludeGroup("net.fabricmc")
                excludeGroup("net.fabricmc.fabric-api")
                excludeGroup("net.minecraftforge")
                excludeGroup("net.neoforged")
                excludeGroupByRegex("net\\.neoforged(\\..*)?")
                excludeGroup("org.parchmentmc.data")
                excludeGroup("thedarkcolour")
            }
        }
    }

    if (kotlinEnabled) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")
        extensions.configure<KotlinJvmProjectExtension> {
            jvmToolchain(javaVersion)
            val runtime = when (loaderName) {
                "fabric" -> prop("fabric_language_kotlin_version").substringAfter("+kotlin.")
                else -> prop("kotlin_runtime_version")
            }
            val api = KotlinApi.fromVersion(runtime.substringBeforeLast('.'))
            if (api < KotlinApi.KOTLIN_2_1) {
                compilerOptions.apiVersion.set(KotlinApi.KOTLIN_2_1)
                compilerOptions.freeCompilerArgs.add("-Xsuppress-version-warnings")
            } else {
                compilerOptions.apiVersion.set(api.coerceAtLeast(KotlinApi.KOTLIN_2_2))
            }
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.release.set(javaVersion)
        if (name == "compileJava" && (minecraftVersion == "1.21.1" || minecraftVersion == "26.1")) {
            doLast {
                FtbControlRewardVoidClaimBridgePatcher.patch(destinationDirectory.get().asFile)
            }
        }
    }
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.fromTarget(javaVersion.toString()))
        if (name == "compileKotlin" && (minecraftVersion == "1.21.1" || minecraftVersion == "26.1")) {
            doLast {
                FtbControlRewardVoidClaimBridgePatcher.patch(destinationDirectory.get().asFile)
            }
        }
    }
    tasks.withType<org.gradle.jvm.tasks.Jar>().configureEach {
        exclude("rebel.xml")
        if (name == "sourcesJar") {
            from(rootProject.layout.projectDirectory.file("LICENSE")) { into("META-INF/dlc-manager") }
        }
    }
    val mixinTestJar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
    @Suppress("UNCHECKED_CAST")
    val dlcTestExecutionService = rootProject.extensions.extraProperties.get("dlcTestExecutionService")
        as Provider<out BuildService<*>>
    tasks.withType<Test>().configureEach {
        dependsOn(mixinTestJar)
        inputs.file(mixinTestJar)
        systemProperty("java.awt.headless", "true")
        systemProperty("apple.awt.UIElement", "true")
        maxParallelForks = 1
        forkEvery = 0
        usesService(dlcTestExecutionService)
        systemProperty("dlc_manager.test.loader", loaderName)
        jvmArgumentProviders.add(CommandLineArgumentProvider {
            listOf("-Ddlc_manager.test.jar=${mixinTestJar.get().asFile.absolutePath}")
        })
        if (loaderName == "forge") {
            dependsOn("generateDLIConfig")
            val launchConfig = rootProject.layout.projectDirectory.file(".gradle/loom-cache/projects/$nodeName/launch.cfg")
            inputs.file(launchConfig)
            systemProperty("dlc_manager.test.launchConfig", launchConfig.asFile.absolutePath)
        }
    }

    val hasOfficialKubeJs = !(loaderName == "fabric" && (minecraftVersion == "1.21.1" || minecraftVersion.startsWith("26.1")))
    tasks.withType<ProcessResources>().configureEach {
        if (name == "processResources") {
            exclude("META-INF/dlc-manager/dlc-definition.json")
            from(rootProject.layout.projectDirectory.file("LICENSE")) { into("META-INF/dlc-manager") }
            val updateDefinition = rootProject.layout.projectDirectory.file("src/main/resources/META-INF/dlc-manager/dlc-definition.json")
            inputs.file(updateDefinition)
            inputs.property("hasOfficialKubeJs", hasOfficialKubeJs)
            doLast {
                val target = destinationDir.resolve("META-INF/dlc-manager/dlc-definition.json")
                target.parentFile.mkdirs()
                updateDefinition.asFile.copyTo(target, overwrite = true)

                val classFilterFile = destinationDir.resolve("kubejs.classfilter.txt")
                classFilterFile.writeText(
                    "+com.cozooo.dlc_manager.compat.kubejs\n" +
                        "+com.cozooo.dlc_manager.compat.kubejs.DlcKubeJsApi\n" +
                        "+com.cozooo.dlc_manager.core.control\n"
                )
                val pluginsFile = destinationDir.resolve("kubejs.plugins.txt")
                val bindingsFile = destinationDir.resolve("kubejs.bindings.txt")
                if (hasOfficialKubeJs) {
                    pluginsFile.writeText("com.cozooo.dlc_manager.compat.kubejs.DlcKubeJsPlugin\n")
                    bindingsFile.delete()
                } else {
                    bindingsFile.writeText("* DlcManager com.cozooo.dlc_manager.compat.kubejs.DlcKubeJsApi INSTANCE\n")
                    pluginsFile.delete()
                }
            }
        }
    }

    val stonecutterBuild = extensions.getByType<StonecutterBuildExtension>()

    if (kotlinEnabled) {
        extensions.configure<KotlinJvmProjectExtension> {
            sourceSets.named("main") {
                kotlin.setSrcDirs(listOf(layout.projectDirectory.dir("src/main/kotlin")))
            }
        }
    }

    extensions.configure<SourceSetContainer> {
        named("main") {
            stonecutterBuild.tasks.configureSource(this)
        }
        named("test") {
            stonecutterBuild.tasks.configureSource(this)
        }
    }

    if (kotlinEnabled) {
        val mainSources = stonecutterBuild.tasks.links.getByName("main").processed
        tasks.named("compileKotlin") {
            dependsOn(mainSources)
        }
    }

    tasks.matching { it.name == "ideaSyncTask" }.configureEach {
        dependsOn(
            gradle.includedBuild("dlcBootstrap").task(":prepareIdeSources"),
            gradle.includedBuild("dlcJavafxManager").task(":syncReusedCommonJava"),
            gradle.includedBuild("dlcDesktopManager").task(":syncSharedKotlin"),
        )
    }

    if (kotlinExcludeJavaCompile) {
        extensions.configure<SourceSetContainer> {
            named("main") {
                java.setSrcDirs(emptyList<File>())
            }
        }
        tasks.named<JavaCompile>("compileJava") {
            enabled = false
            setDependsOn(emptyList<Any>())
        }
        val clearMainJavaClasses = tasks.register<Delete>("clearMainJavaClasses") {
            delete(tasks.named<JavaCompile>("compileJava").flatMap { it.destinationDirectory })
        }
        tasks.named<Jar>("jar") {
            dependsOn(clearMainJavaClasses)
        }
    }

    val kffDependencyText = if (kotlinEnabled && (loaderName == "forge" || loaderName == "neoforge")) {
        """

        [[dependencies.${prop("mod_id")}]]
        modId="kotlinforforge"
        mandatory=true
        versionRange="${prop("kotlin_for_forge_version_range")}"
        ordering="NONE"
        side="BOTH"
        """.trimIndent()
    } else {
        ""
    }
    configure<ModSettingsExtension> {
        runDirectory = rootProject.layout.projectDirectory.dir("run/$loaderName/$minecraftVersion/client")
        testClientRunDirectory = rootProject.layout.projectDirectory.dir("run/$loaderName/$minecraftVersion/client")
        testServerRunDirectory = rootProject.layout.projectDirectory.dir("run/$loaderName/$minecraftVersion/server")
        generatedResources = layout.buildDirectory.dir("generated/resources").get()
        accessWidenerProcessing = false
        variableReplacements.set(
            mapOf<String, Any>(
                "mod_id" to prop("mod_id"),
                "mod_name" to prop("mod_name"),
                "mod_description" to prop("mod_description"),
                "mod_version" to prop("mod_version"),
                "mod_author" to prop("mod_author"),
                "curseforge_project_id" to prop("curseforge_project_id"),
                "modrinth_project_id" to prop("modrinth_project_id"),
                "mc_version" to prop("minecraft_version"),
                "mc_version_range" to prop("minecraft_version_range"),
                "java_version" to prop("java_version"),
                "fabric_loader_version" to optionalProp("fabric_loader_version").orEmpty(),
                "fabric_api_version" to optionalProp("fabric_api_version").orEmpty(),
                "fabric_api_version_range" to optionalProp("fabric_api_version_range").orEmpty(),
                "forge_loader_version_range" to optionalProp("forge_loader_version_range").orEmpty(),
                "forge_minecraft_version_range" to optionalProp("forge_minecraft_version_range").orEmpty(),
                "neoforge_loader_version_range" to optionalProp("neoforge_loader_version_range").orEmpty(),
                "neoforge_version_range" to optionalProp("neoforge_version_range").orEmpty(),
                "neoforge_minecraft_version_range" to optionalProp("neoforge_minecraft_version_range").orEmpty(),
                "kotlin_for_forge_dependency" to kffDependencyText,
                "apricity_ui_version" to prop("apricity_ui_version"),
                "pack_format" to prop("pack_format"),
            )
        )
    }

    if (loaderName == "fabric" && kotlinEnabled) {
        tasks.named<ProcessResources>("processResources") {
            inputs.property("fabricLanguageKotlinVersion", prop("fabric_language_kotlin_version"))
            doLast {
                val outputFile = destinationDir.resolve("fabric.mod.json")
                if (!outputFile.isFile) {
                    return@doLast
                }
                @Suppress("UNCHECKED_CAST")
                val json = JsonSlurper().parse(outputFile) as MutableMap<String, Any?>
                @Suppress("UNCHECKED_CAST")
                val depends = json["depends"] as MutableMap<String, Any?>
                depends["fabric-language-kotlin"] = "*"
                val patched = JsonOutput.prettyPrint(JsonOutput.toJson(json)) + "\n"
                if (outputFile.readText() != patched) {
                    outputFile.writeText(patched)
                }
            }
        }
    }

    afterEvaluate {
        val modSettings = extensions.getByType<ModSettingsExtension>()
        val keepFabricGametestEntrypoint = gradle.startParameter.taskNames.any { taskName ->
            taskName.contains("gametest", ignoreCase = true) ||
                taskName.contains("testActiveClient", ignoreCase = true) ||
                taskName.contains("testActiveServer", ignoreCase = true)
        }
        val shouldCleanFabricGametest = loaderName == "fabric" &&
            modSettings.gametestEntrypointCleanup &&
            !keepFabricGametestEntrypoint
        val resourcesMainDir = layout.buildDirectory.dir("resources/main").get().asFile

        tasks.withType<ProcessResources>().configureEach {
            val stonecraftProjectActions = actions.filter { wrapper ->
                val unwrapped = runCatching {
                    val field = wrapper.javaClass.getDeclaredField("action")
                    field.isAccessible = true
                    field.get(wrapper)
                }.getOrNull() ?: wrapper
                unwrapped.javaClass.name.startsWith("gg.meza.stonecraft.configurations.ProcessResourcesKt$") &&
                    unwrapped.javaClass.declaredFields.any { Project::class.java.isAssignableFrom(it.type) }
            }
            if (stonecraftProjectActions.isNotEmpty()) {
                actions.removeAll(stonecraftProjectActions)
                doLast(StonecraftProcessResourcesCleanupAction(resourcesMainDir, shouldCleanFabricGametest))
            }
        }
    }

    extensions.configure<LoomGradleExtensionAPI> {
        if (loaderName == "forge") {
            forge.mixinConfig("dlc_manager.mixins.json")
        }
        runs.named("server") {
            runDirectory.set(rootProject.layout.projectDirectory.dir("run/$loaderName/$minecraftVersion/server"))
        }
    }

    configurations {
        maybeCreate("embedded")
        if (loaderName == "neoforge" && kotlinEnabled) {
            maybeCreate("kotlinForForgeModDiscovery")
        }
        if (loaderName == "neoforge") {
            named("testRuntimeClasspath") {
                exclude(group = "net.neoforged", module = "neoforge")
            }
        }
    }
    if (loaderName == "fabric") {
        configurations.findByName("modApi")?.dependencies?.removeIf {
            it.group == "net.fabricmc.fabric-api" &&
                it.name == "fabric-gametest-api-v1" &&
                it.version == prop("fabric_version")
        }
    }
    configureLocalDevMods(loaderName, minecraftVersion)

    val libs = (stonecutterBuild as org.gradle.api.plugins.ExtensionAware)
        .extensions.getByType<org.gradle.accessors.dm.LibrariesForStonecutterLibs>()

    fun addEmbedded(notation: Any) {
        if (notation is Provider<*>) {
            dependencies.addProvider("implementation", notation)
            dependencies.addProvider("include", notation)
        } else {
            dependencies.add("implementation", notation)
            dependencies.add("include", notation)
        }
    }

    listOf("modImplementation", "modCompileOnly", "implementation", "compileOnly", "include", "forgeRuntimeLibrary", "testImplementation", "testRuntimeOnly").forEach { configurations.maybeCreate(it) }
    dependencies {
        val modDependencyConfiguration = if (minecraftVersion == "26.1") "implementation" else "modImplementation"
        val kubeJsCompileOnlyConfiguration = if (minecraftVersion == "26.1") "compileOnly" else "modCompileOnly"
        val architecturyDependency = when (loaderName) {
            "fabric" -> "dev.architectury:architectury-fabric:${prop("architectury_api_version")}"
            "forge" -> "dev.architectury:architectury-forge:${prop("architectury_api_version")}"
            "neoforge" -> "dev.architectury:architectury-neoforge:${prop("architectury_api_version")}"
            else -> error("Unsupported loader: $loaderName")
        }
        add(modDependencyConfiguration, architecturyDependency)

        val apricityDependency = "com.sighs:ApricityUI-$loaderName-$minecraftVersion:$apricityUiVersion"
        add(modDependencyConfiguration, apricityDependency)

        if (kotlinEnabled && loaderName != "forge") {
            listOf(
                "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:${rootProject.prop("kotlin_coroutines_version")}",
                "org.jetbrains.kotlinx:kotlinx-serialization-json-jvm:${rootProject.prop("kotlin_serialization_version")}",
            ).forEach { library ->
                add("compileOnly", library)
                add("testImplementation", library)
            }
        }

        when (nodeName) {
            "1.18.2-forge" -> listOf(libs.kubejs.modrinth, libs.rhino.modrinth)
            "1.19.2-forge", "1.20.1-forge" -> listOf(libs.kubejs.forge, libs.rhino.forge)
            "1.20.1-fabric" -> listOf(libs.kubejs.fabric, libs.rhino.fabric)
            "1.21.1-neoforge", "26.1-neoforge" -> listOf(libs.kubejs.neoforge, libs.rhino.common)
            else -> emptyList()
        }.forEach { dependencyProvider ->
            kubeJsCompileOnlyConfiguration(dependencyProvider) {
                isTransitive = false
            }
        }

        val ftbQuestsCompileOnlyConfiguration = if (minecraftVersion == "26.1") "compileOnly" else "modCompileOnly"
        val ftbDependencies = buildList {
            when (loaderName) {
                "forge" -> {
                    add(libs.ftb.quests.forge)
                    add(libs.ftb.library.forge)
                    add(libs.ftb.teams.forge)
                }
                "fabric" -> {
                    add(libs.ftb.quests.fabric)
                    add(libs.ftb.library.fabric)
                    add(libs.ftb.teams.fabric)
                }
                "neoforge" -> {
                    add(libs.ftb.quests.neoforge)
                    add(libs.ftb.library.neoforge)
                    add(libs.ftb.teams.neoforge)
                }
            }
            if (minecraftVersion == "26.1") {
                add(libs.ftb.quests.common)
                add(libs.ftb.library.common)
                add(libs.ftb.teams.common)
                add(libs.json5)
            }
        }
        ftbDependencies.forEach { dependencyProvider ->
            ftbQuestsCompileOnlyConfiguration(dependencyProvider) {
                isTransitive = false
            }
        }

        if (loaderName == "fabric") {
            if (kotlinEnabled) {
                add(modDependencyConfiguration, "net.fabricmc:fabric-language-kotlin:${prop("fabric_language_kotlin_version")}")
            }
        }

        if (loaderName == "forge") {
            if (kotlinEnabled) {
                add("implementation", "thedarkcolour:kotlinforforge:${prop("kotlin_for_forge_version")}")
            }
        }

        if (loaderName == "neoforge") {
            if (kotlinEnabled) {
                add("kotlinForForgeModDiscovery", "thedarkcolour:kotlinforforge-neoforge:${prop("kotlin_for_forge_version")}") {
                    isTransitive = false
                }
                if (minecraftVersion == "26.1") {
                    val kotlinRuntimeVersion = optionalProp("kotlin_runtime_version")
                        ?: error("Missing Kotlin runtime version for ${nodeName}")
                    add(modDependencyConfiguration, "org.jetbrains.kotlin:kotlin-reflect:$kotlinRuntimeVersion")
                }
                add(modDependencyConfiguration, "thedarkcolour:kfflang-neoforge:${prop("kotlin_for_forge_version")}") {
                    isTransitive = false
                }
                add(modDependencyConfiguration, "thedarkcolour:kffmod-neoforge:${prop("kotlin_for_forge_version")}") {
                    isTransitive = false
                }
            }
        }

        addEmbedded(libs.dclanguage)
        addEmbedded("com.cozooo.dlc_manager:dlc_fileops_helper:${prop("file_ops_helper_version")}")
        addEmbedded(libs.commonmark)
        addEmbedded(libs.commonmark.strikethrough)

        if (loaderName == "forge" || loaderName == "neoforge") {
            "forgeRuntimeLibrary"(libs.dclanguage)
            add("forgeRuntimeLibrary", "com.cozooo.dlc_manager:dlc_fileops_helper:${prop("file_ops_helper_version")}")
            "forgeRuntimeLibrary"(libs.commonmark)
            "forgeRuntimeLibrary"(libs.commonmark.strikethrough)
        }

        add("testImplementation", "org.junit.jupiter:junit-jupiter:${rootProject.prop("junit_jupiter_version")}")
        add("testRuntimeOnly", "org.junit.jupiter:junit-jupiter-engine:${rootProject.prop("junit_jupiter_version")}")
        add("testRuntimeOnly", "org.junit.platform:junit-platform-launcher")
        if (loaderName == "forge" && (minecraftVersion == "1.18.2" || minecraftVersion == "1.19.2")) {
            addEmbedded(libs.joml)
            "forgeRuntimeLibrary"(libs.joml)
        }
    }

    if (loaderName == "forge" || loaderName == "neoforge") {
        val distributionJar = rootProject.layout.projectDirectory.file(
            "output/${rootProject.prop("mod_version")}/DLC-Manager-${rootProject.prop("mod_version")}-$loaderName-$minecraftVersion.jar"
        )
        val serviceBuild = if (kotlinEnabled) "build/dlc-bootstrap" else "build/java-only/dlc-bootstrap"
        val bootstrapJar = rootProject.layout.projectDirectory.file(
            "$serviceBuild/services/$loaderName/DLC-Manager-bootstrap-$loaderName-$minecraftVersion-${rootProject.prop("mod_version")}.jar"
        )
        val payloadTaskName = if (tasks.findByName("remapJar") != null) "remapJar" else "jar"
        val devPayload = if (payloadTaskName == "remapJar") {
            rootProject.layout.projectDirectory.file(
                "build/$nodeName/distribution/payload/DLC-Manager-${rootProject.prop("mod_version")}-$loaderName-$minecraftVersion.jar"
            )
        } else distributionJar
        listOf("client", "server").forEach { side ->
            val sideName = side.replaceFirstChar { it.uppercase() }
            val prepareDistribution = tasks.register<Copy>("prepare${sideName}DlcDistribution") {
                dependsOn(payloadTaskName, gradle.includedBuild("dlcBootstrap").task(":${loaderName}BootstrapJar"))
                from(bootstrapJar)
                into(rootProject.layout.projectDirectory.dir("run/$loaderName/$minecraftVersion/$side/mods"))
                doFirst {
                    destinationDir.listFiles()?.filter {
                        (it.name.startsWith("DLC-Manager-bootstrap-$loaderName-$minecraftVersion-") ||
                            (it.name.startsWith("DLC-Manager-") &&
                                (it.name.endsWith("-$loaderName-$minecraftVersion.jar") ||
                                    it.name.startsWith("DLC-Manager-$loaderName-$minecraftVersion-")))) &&
                            it.name.endsWith(".jar")
                    }?.forEach(File::delete)
                }
            }
            tasks.matching { it.name == "run$sideName" || it.name == "configureMinecraft$sideName" }.configureEach {
                dependsOn(prepareDistribution)
            }
        }
        tasks.matching { it.name == "runClient" || it.name == "runServer" }.configureEach {
            if (this is JavaExec) {
                jvmArgs("-Ddlc_manager.dev.mod.path=${devPayload.asFile.absolutePath}")
                jvmArgs("-Ddlc_manager.distribution.path=${devPayload.asFile.absolutePath}")
            }
        }
        val mainSourceSet = extensions.getByType<SourceSetContainer>().named("main").get()
        extensions.configure<LoomGradleExtensionAPI> {
            runs.configureEach {
                mods {
                    maybeCreate(prop("mod_id")).apply {
                        modFiles.setFrom(mainSourceSet.output)
                        mainSourceSet.output.resourcesDir?.let { mainResourceDirectory.set(it) }
                    }
                }
            }
        }
    }

    if (loaderName == "neoforge" && kotlinEnabled) {
        val discoveryJarName = "kotlinforforge-neoforge.jar"
        val discoveryJar = layout.buildDirectory.file("kotlinForForgeModDiscovery/$discoveryJarName")
        val prepareKotlinForForgeModDiscovery = tasks.register<Copy>("prepareKotlinForForgeModDiscovery") {
            from(configurations.getByName("kotlinForForgeModDiscovery"))
            into(discoveryJar.map { it.asFile.parentFile })
            rename { discoveryJarName }
        }
        tasks.matching {
            it.name == "generateDLIConfig" || it.name == "runClient" || it.name == "runServer"
        }.configureEach {
            dependsOn(prepareKotlinForForgeModDiscovery)
        }
        extensions.configure<LoomGradleExtensionAPI> {
            runs.configureEach {
                mods {
                    maybeCreate("kotlinforforge").modFiles.from(files(discoveryJar).builtBy(prepareKotlinForForgeModDiscovery))
                }
            }
        }
    }

    tasks.named<Jar>("jar") {
        archiveClassifier.set("dev")
    }

    tasks.withType<ShadowJar>().configureEach {
        archiveClassifier.set("dev-shadow")
    }

    val distributionJar = rootProject.layout.projectDirectory.file(
        "output/${rootProject.prop("mod_version")}/DLC-Manager-${rootProject.prop("mod_version")}-$loaderName-$minecraftVersion.jar"
    )
    val earlyLoading = loaderName == "forge" || loaderName == "neoforge"
    val remappedJar: org.gradle.api.tasks.TaskProvider<out AbstractArchiveTask> = if (tasks.findByName("remapJar") != null) {
        tasks.named<RemapJarTask>("remapJar") {
            archiveFileName.set(distributionJar.asFile.name)
            if (earlyLoading) destinationDirectory.set(layout.buildDirectory.dir("distribution/payload"))
            else destinationDirectory.set(rootProject.layout.projectDirectory.dir("output/${rootProject.prop("mod_version")}"))
        }
    } else {
        tasks.named<Jar>("jar") {
            archiveFileName.set(distributionJar.asFile.name)
            destinationDirectory.set(rootProject.layout.projectDirectory.dir("output/${rootProject.prop("mod_version")}"))
        }
    }
    if (earlyLoading) {
        val serviceBuild = if (kotlinEnabled) "build/dlc-bootstrap" else "build/java-only/dlc-bootstrap"
        val serviceJar = rootProject.layout.projectDirectory.file(
            "$serviceBuild/services/$loaderName/DLC-Manager-bootstrap-$loaderName-$minecraftVersion-${rootProject.prop("mod_version")}.jar"
        )
        val remappedArchive = remappedJar.flatMap { it.archiveFile }
        val serviceJarFile = serviceJar.asFile
        val distributionJarFile = distributionJar.asFile
        val cleanupPrefix = "DLC-Manager-bootstrap-$loaderName-$minecraftVersion-"
        val packageDistribution = tasks.register<JavaExec>("packageDistribution") {
            group = "build"
            description = "Package the early service and main mod into one distributable JAR."
            dependsOn(remappedJar, gradle.includedBuild("dlcBootstrap").task(":${loaderName}BootstrapJar"))
            inputs.files(serviceJarFile, remappedArchive)
            outputs.file(distributionJarFile)
            classpath = files(serviceJarFile)
            javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) })
            mainClass.set("com.cozooo.dlc_bootstrap.launch.DlcDistributionAssembler")
            systemProperty("java.awt.headless", "true")
            systemProperty("apple.awt.UIElement", "true")
            argumentProviders.add(CommandLineArgumentProvider {
                listOf(
                    serviceJarFile.absolutePath,
                    remappedArchive.get().asFile.absolutePath,
                    distributionJarFile.absolutePath,
                )
            })
            doLast {
                distributionJarFile.parentFile.listFiles()?.filter {
                    it.name.startsWith(cleanupPrefix) && it.name.endsWith(".jar")
                }?.forEach(File::delete)
            }
        }
        if (remappedJar.name == "jar") {
            tasks.withType<Test>().configureEach { dependsOn(packageDistribution) }
        }
        remappedJar.configure { finalizedBy(packageDistribution) }
    }
    tasks.named("publishMods") {
        dependsOn(if (earlyLoading) "packageDistribution" else remappedJar)
    }
    tasks.matching { it.name in setOf("publishMods", "publishModrinth", "publishCurseforge") }.configureEach {
        dependsOn(":validateModPublishInputs")
    }

    configure<ModPublishExtension> {
        dryRun.set(publishDryRun)
        if (earlyLoading) file.set(tasks.named("packageDistribution").map { distributionJar })
        else file.set(remappedJar.flatMap { it.archiveFile })
        version.set("${rootProject.prop("mod_version")}")
        changelog.set(rootProject.providers.provider { rootProject.modPublishChangelog() })
        type.set(rootProject.modPublishReleaseType())
        modLoaders.set(normalizeModLoaders(modPublishLoaderName(loaderName)))

        if ("modrinth" in publishPlatforms) {
            modrinth {
                accessToken.set(modrinthToken ?: "")
                projectId.set(rootProject.prop("modrinth_project_id"))
                version.set(rootProject.prop("mod_version"))
                displayName.set(rootProject.modPublishDisplayName(loaderName, minecraftVersion))
                minecraftVersions.add(minecraftVersion)
                environment.set(CLIENT_AND_SERVER)
                publishDependencySlugs.forEach { dependencySlug ->
                    requires {
                        slug.set(dependencySlug)
                        version.set(modrinthDependencyVersions.map { it.getValue(dependencySlug) })
                    }
                }
            }
        }

        if ("curseforge" in publishPlatforms) {
            curseforge {
                accessToken.set(curseforgeToken ?: "")
                projectId.set(rootProject.prop("curseforge_project_id"))
                displayName.set(rootProject.modPublishDisplayName(loaderName, minecraftVersion))
                minecraftVersions.add(minecraftVersion)
                client.set(true)
                server.set(true)
                requires(*publishDependencySlugs.toTypedArray())
            }
        }
    }

    tasks.register("validateModPublishInputs") {
        group = "verification"
        description = "Validate Modrinth and CurseForge publishing metadata for this node."
        notCompatibleWithConfigurationCache("Validates ModPublishExtension configuration at execution time.")
        outputs.upToDateWhen { false }
        doLast {
            val publishExtension = project.extensions.getByType<ModPublishExtension>()
            require(rootProject.modPublishChangelog().isNotBlank()) {
                "ModPublish changelog must come from the exact Website version directory or an explicit override."
            }
            require(publishExtension.type.get() == rootProject.modPublishReleaseType()) {
                "Unexpected ModPublish release type for ${rootProject.prop("mod_version")}: ${publishExtension.type.get()}"
            }
            val modrinth = publishExtension.platforms.findByName("modrinth") as? ModrinthOptions
            val curseforge = publishExtension.platforms.findByName("curseforge") as? CurseforgeOptions

            if ("modrinth" !in publishPlatforms) {
                require(modrinth == null) {
                    "Modrinth publishing is configured for $nodeName but mod_publish_platform excludes it."
                }
            } else {
                val configured = requireNotNull(modrinth) {
                    "Modrinth publishing is not configured for $nodeName."
                }
                require(rootProject.prop("modrinth_project_id").isNotBlank()) {
                    "Missing modrinth_project_id in gradle.properties."
                }
                require(rootProject.prop("modrinth_project_id").matches(Regex("[0-9a-zA-Z]{8}"))) {
                    "Invalid modrinth_project_id: ${rootProject.prop("modrinth_project_id")}"
                }
                require(!modrinthToken.isNullOrBlank() || publishDryRun) {
                    "Missing MODRINTH_TOKEN for $nodeName; set the environment variable, " +
                        "add modrinth_token to ~/.gradle/gradle.properties, or use -Pmod_publish_dry_run=true."
                }
                require(configured.projectId.get() == rootProject.prop("modrinth_project_id")) {
                    "Unexpected Modrinth project ID for $nodeName: ${configured.projectId.get()}"
                }
                require(configured.version.get() == rootProject.prop("mod_version")) {
                    "Unexpected Modrinth version for $nodeName: ${configured.version.get()}"
                }
                require(configured.minecraftVersions.get() == listOf(minecraftVersion)) {
                    "Unexpected Modrinth Minecraft versions for $nodeName: ${configured.minecraftVersions.get()}"
                }
                require(configured.modLoaders.get().map(String::lowercase) == listOf(loaderName)) {
                    "Unexpected Modrinth loaders for $nodeName: ${configured.modLoaders.get()}"
                }
                require(configured.displayName.get() == rootProject.modPublishDisplayName(loaderName, minecraftVersion)) {
                    "Unexpected Modrinth version subtitle for $nodeName: ${configured.displayName.get()}"
                }
                require(configured.environment.get() == configured.CLIENT_AND_SERVER) {
                    "Unexpected Modrinth environment for $nodeName: ${configured.environment.get()}"
                }
                require(configured.featured.get() == false) {
                    "Unexpected Modrinth featured flag for $nodeName: ${configured.featured.get()}"
                }
                require(configured.accessToken.orNull == modrinthToken.orEmpty()) {
                    "Unexpected Modrinth access token for $nodeName."
                }
                val dependencies = configured.dependencies.get().map { it.slug.get() to it.version.orNull }
                require(dependencies == modrinthDependencyVersions.get().toList()) {
                    "Unexpected Modrinth dependency versions for $nodeName: $dependencies"
                }
            }

            if ("curseforge" !in publishPlatforms) {
                require(curseforge == null) {
                    "CurseForge publishing is configured for $nodeName but mod_publish_platform excludes it."
                }
            } else {
                val configured = requireNotNull(curseforge) {
                    "CurseForge publishing is not configured for $nodeName."
                }
                require(rootProject.prop("curseforge_project_id").isNotBlank()) {
                    "Missing curseforge_project_id in gradle.properties."
                }
                require(rootProject.prop("curseforge_project_id").matches(Regex("[0-9]+"))) {
                    "Invalid curseforge_project_id: ${rootProject.prop("curseforge_project_id")}"
                }
                require(!curseforgeToken.isNullOrBlank() || publishDryRun) {
                    "Missing CURSEFORGE_TOKEN for $nodeName; set the environment variable, " +
                        "add curseforge_token to ~/.gradle/gradle.properties, or use -Pmod_publish_dry_run=true."
                }
                require(configured.projectId.get() == rootProject.prop("curseforge_project_id")) {
                    "Unexpected CurseForge project ID for $nodeName: ${configured.projectId.get()}"
                }
                require(configured.displayName.get() == rootProject.modPublishDisplayName(loaderName, minecraftVersion)) {
                    "Unexpected CurseForge display name for $nodeName: ${configured.displayName.get()}"
                }
                require(configured.minecraftVersions.get() == listOf(minecraftVersion)) {
                    "Unexpected CurseForge Minecraft versions for $nodeName: ${configured.minecraftVersions.get()}"
                }
                require(configured.client.get() && configured.server.get()) {
                    "CurseForge must target both client and server for $nodeName."
                }
                require(configured.changelogType.get() == "markdown") {
                    "Unexpected CurseForge changelog type for $nodeName: ${configured.changelogType.get()}"
                }
                require(configured.accessToken.orNull == curseforgeToken.orEmpty()) {
                    "Unexpected CurseForge access token for $nodeName."
                }
                require(configured.dependencies.get().map { it.slug.get() } == publishDependencySlugs) {
                    "Unexpected CurseForge dependencies for $nodeName."
                }
            }
        }
    }

    publishing {
        publications {
            create<MavenPublication>("mavenJava") {
                components.findByName("java")?.let { from(it) }
                groupId = rootProject.prop("mod_group")
                artifactId = "$loaderName-$minecraftVersion"
                version = rootProject.prop("mod_version")
            }
        }
    }
}
