import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import dev.kikugie.stonecutter.build.StonecutterBuildExtension
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileCollection
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskAction
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion as KotlinApi
import java.util.Properties

plugins {
    java
    id("org.jetbrains.kotlin.jvm") apply false
    id("com.gradleup.shadow") version "8.3.11"
}

abstract class DlcBootstrapTestExecutionService : BuildService<BuildServiceParameters.None>

abstract class GenerateBootstrapRuntimeServicesTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val directory = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        directory.resolve("META-INF/services/com.cozooo.dlc_bootstrap.launch.DlcBootstrapEntrypoint").apply {
            parentFile.mkdirs()
            writeText("com.cozooo.dlc_bootstrap.internal.bootstrap.DlcBootstrapService\n")
        }
    }
}

abstract class GenerateBootstrapProfileTask : DefaultTask() {
    @get:Input
    abstract val loader: Property<String>

    @get:Input
    abstract val minecraft: Property<String>

    @get:Input
    abstract val kotlinEnabled: Property<Boolean>

    @get:Input
    abstract val kotlinStdlibVersion: Property<String>

    @get:Input
    abstract val kotlinStdlibUpperBound: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val bootstrapLibraries: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val loaderValue = loader.get()
        val minecraftValue = minecraft.get()
        val isKotlin = kotlinEnabled.get()
        val stdlibVersion = kotlinStdlibVersion.get()
        val stdlibUpperBound = kotlinStdlibUpperBound.get()
        val directory = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val service = if (loaderValue == "forge") {
            "net.minecraftforge.forgespi.locating.IModLocator"
        } else {
            "net.neoforged.neoforgespi.locating.IModFileCandidateLocator"
        }
        val provider = if (loaderValue == "forge") "DlcForgePayloadBridge" else "DlcNeoForgePayloadBridge"
        directory.resolve("META-INF/services/$service").apply { parentFile.mkdirs() }
            .writeText("com.cozooo.dlc_bootstrap.launch.$provider\n")
        directory.resolve("META-INF/services/cpw.mods.modlauncher.api.ITransformationService")
            .writeText("com.cozooo.dlc_bootstrap.launch.DlcBootstrapBridge\n")
        val libraries = bootstrapLibraries.files.sortedBy { it.name }
        directory.resolve("dlc-bootstrap.properties").writeText(
            "loader=$loaderValue\nminecraft=$minecraftValue\nruntimeLibraries=${libraries.joinToString(",") { "META-INF/jarjar/${it.name}" }}\n"
        )
        if (isKotlin) {
            directory.resolve("META-INF/jarjar/metadata.json").apply { parentFile.mkdirs() }.writeText(
                libraries.joinToString(prefix = "{\"jars\":[", postfix = "]}") { library ->
                    val artifact = library.name.removeSuffix("-$stdlibVersion.jar")
                    """{"identifier":{"group":"org.jetbrains.kotlin","artifact":"$artifact"},"version":{"range":"[$stdlibVersion,$stdlibUpperBound)","artifactVersion":"$stdlibVersion"},"path":"META-INF/jarjar/${library.name}"}"""
                }
            )
        }
        directory.resolve("META-INF/NOTICE.txt").writeText(
            "DLC Manager early installation service: bundled third-party components.\n" +
                "Gson 2.10.1 (Apache-2.0): META-INF/dlc-manager/licenses/GSON-COPYRIGHT.txt\n" +
                (if (isKotlin) "Kotlin JVM Standard Library $stdlibVersion: META-INF/dlc-manager/licenses/kotlin/ATTRIBUTION.txt\n" else "") +
                "License files apply to the identified third-party components; DLC Manager retains its own license.\n"
        )
    }
}

class BootstrapTestJvmArgsProvider(
    @get:Input val bootstrapTestTarget: String,
    @get:Input val minecraftVersion: String,
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) val bootstrapLibraries: FileCollection,
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) val neoForgeModLauncher: FileCollection,
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) val forgeLocatorApi: FileCollection,
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) val neoForgeLocatorApi: FileCollection,
    @get:Input val artifactProperties: Map<String, String>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> {
        val kotlinStdlib = if (minecraftVersion == "26.1") {
            bootstrapLibraries.files.find { it.name.startsWith("kotlin-stdlib-") }
        } else {
            bootstrapLibraries.files.singleOrNull()
        }
        return buildList {
            add("-DbootstrapTestTarget=$bootstrapTestTarget")
            add("-DkotlinStdlibJar=${kotlinStdlib?.absolutePath ?: ""}")
            add("-DneoForgeModLauncher=${neoForgeModLauncher.singleFile.absolutePath}")
            add("-DforgeLocatorApi=${forgeLocatorApi.asPath}")
            add("-DneoforgeLocatorApi=${neoForgeLocatorApi.asPath}")
            artifactProperties.forEach { (key, value) -> add("-D$key=$value") }
        }
    }
}

val maxConcurrentBootstrapTests = (
    providers.gradleProperty("dlc_test_max_concurrent").orNull?.toIntOrNull() ?: 1
).coerceAtLeast(1)
val dlcBootstrapTestExecutionService: Provider<out BuildService<*>> = gradle.sharedServices.registerIfAbsent(
    "dlcBootstrapTestExecutionService",
    DlcBootstrapTestExecutionService::class.java
) {
    maxParallelUsages.set(maxConcurrentBootstrapTests)
}

val managerRoot = isolated.rootProject.projectDirectory.asFile.resolve("../..").canonicalFile
data class BootstrapTarget(val node: String, val loader: String, val minecraft: String)

val bootstrapTargets = managerRoot.resolve("versions")
    .listFiles { file ->
        file.isDirectory &&
            file.resolve("gradle.properties").isFile &&
            (file.name.endsWith("-forge") || file.name.endsWith("-neoforge"))
    }
    ?.map { directory ->
        val node = directory.name
        BootstrapTarget(
            node = node,
            loader = node.substringAfterLast('-'),
            minecraft = node.substringBeforeLast('-'),
        )
    }
    ?.sortedBy { it.node }
    ?: emptyList()
require(bootstrapTargets.isNotEmpty()) { "The main project does not declare Forge or NeoForge StoneCutter nodes" }

val managerProperties = Properties().apply { managerRoot.resolve("gradle.properties").inputStream().use(::load) }
val kotlinEnabled = providers.gradleProperty("enable_kotlin").orNull?.toBoolean()
    ?: managerProperties.getProperty("enable_kotlin").toBoolean()
val stonecutterBuild = extensions.findByType<StonecutterBuildExtension>()
val currentTarget = stonecutterBuild?.current?.project?.let { node ->
    bootstrapTargets.singleOrNull { it.node == node }
}
    ?: stonecutterBuild?.let { error("Unknown DLC bootstrap StoneCutter node: ${it.current.project}") }
val kotlinStdlibVersion = currentTarget?.let { target ->
    val targetProperties = managerRoot.resolve("versions/${target.node}/gradle.properties")
    if (targetProperties.isFile) Properties().apply { targetProperties.inputStream().use(::load) }
        .getProperty("kotlin_runtime_version")
        ?.takeIf { it.isNotBlank() } else null
} ?: if (currentTarget == null) managerProperties.getProperty("kotlin_version")
    else error("Missing Kotlin runtime version for ${currentTarget.node}")
val kotlinVersionParts = kotlinStdlibVersion.split('.')
require(kotlinVersionParts.size >= 2) { "Invalid main project Kotlin runtime version: $kotlinStdlibVersion" }
val kotlinStdlibUpperBound = "${kotlinVersionParts[0]}.${kotlinVersionParts[1].toInt() + 1}"
val buildRoot = managerRoot.resolve(if (kotlinEnabled) "build/dlc-bootstrap" else "build/java-only/dlc-bootstrap")
val distributionRoot = buildRoot.resolve("services")

version = providers.gradleProperty("mod_version").getOrElse(managerProperties.getProperty("mod_version"))
layout.buildDirectory.set(
    if (currentTarget == null) buildRoot.resolve("root") else buildRoot.resolve(currentTarget.node)
)

repositories {
    mavenCentral()
    maven("https://libraries.minecraft.net/")
    maven("https://maven.minecraftforge.net/")
    maven("https://maven.neoforged.net/releases/")
}

java { toolchain.languageVersion.set(JavaLanguageVersion.of(21)) }
tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

val sharedClasses = listOf(
    "bootstrap/DlcDistributionPaths",
    "bootstrap/DlcEarlyInstaller",
    "bootstrap/DlcBootstrapI18n",
    "bootstrap/DlcModpackAutoUpdater",
    "bootstrap/DlcStartupRequirements",
    "client/core/DlcZipUtil",
    "client/download/DlcCurseForgeClient",
    "client/download/DlcDownloadCandidate",
    "client/download/DlcDownloadSource",
    "client/download/DlcDownloadHeaderUtil",
    "client/download/DlcDownloadService",
    "client/download/DlcDownloadUtil",
    "client/download/DlcDownloadWorkers",
    "client/download/DlcModrinthClient",
    "client/download/DlcSharedService",
    "client/helper/DlcFileOpsHelperClient",
    "client/notice/DlcNoticeStateStore",
    "client/pack/DlcManifestDownloads",
    "client/pack/DlcPackArchive",
    "client/pack/DlcPackCFResolver",
    "client/pack/DlcPackDcFiles",
    "client/pack/DlcPackInstallPlan",
    "client/pack/DlcPackInstaller",
    "client/pack/DlcPackManifest",
    "client/pack/DlcPackManifestResolver",
    "client/pack/DlcPackMeta",
    "client/pack/DlcPackMetadata",
    "client/pack/DlcPackModrinthManifest",
    "client/pack/DlcPackPackage",
    "client/pack/DlcPackRecovery",
    "client/pack/DlcPackTransaction",
    "client/pack/DlcPackUpdateCoordinator",
    "client/pack/DlcPackUpdateGuard",
    "client/preset/DlcPresetEntry",
    "client/preset/DlcPresetLoader",
    "client/preset/DlcPresetRuntimeState",
    "client/preset/DlcPresetStateStore",
    "client/preset/DlcPresetStatus",
    "client/remote/DlcRemoteEntry",
    "client/remote/DlcRemoteLoader",
    "client/remote/DlcRemoteMarker",
    "client/required/DlcRequiredDependency",
    "client/required/DlcRequiredEntry",
    "client/required/DlcRequiredLoader",
    "client/required/DlcRequiredRuntime",
    "client/required/DlcRequiredRuntimeState",
    "client/required/DlcRequiredService",
    "client/required/DlcRequiredInstaller",
    "client/selfupdate/DlcSelfUpdateService",
    "client/update/DlcPendingUpdate",
    "client/update/DlcPackReleaseUpdateService",
    "client/update/DlcUpdateCompatibility",
    "client/update/DlcUpdateDcParser",
    "client/update/DlcUpdateHashIndex",
    "client/update/DlcUpdateJournal",
    "client/update/DlcUpdateManifest",
    "client/update/DlcUpdateMeta",
    "client/update/DlcUpdateWorldBackup",
    "client/update/DlcUpdatePackage",
    "client/update/DlcUpdateService",
    "client/update/DlcUpdateSkipStore",
    "client/update/DlcUpdateVersion",
    "core/DlcApplier",
    "core/DlcApplyMode",
    "core/DlcCollectionSource",
    "core/DlcConfig",
    "core/DlcConfigTypeSupport",
    "core/DlcVersionUtil",
    "core/DlcDcConfigIO",
    "core/DlcDcFormatUtil",
    "core/DlcDcDefinition",
    "core/DlcDcJsonBridge",
    "core/DlcFileMatch",
    "core/DlcFileSize",
    "core/DlcItem",
    "core/DlcItemFiles",
    "core/DlcJsonExtensions",
    "core/DlcPathExtensions",
    "core/DlcPathUtil",
    "core/DlcPaths",
    "core/DlcResourceHistory",
    "core/DlcRuntimeState",
    "core/DlcScanner",
    "core/DlcStateConfig",
    "core/DlcTmpPaths",
    "core/DlcTooltipLoader",
    "core/DlcType",
    "core/DlcUserPaths",
    "platform/DlcPlatformServices",
    "platform/PlatformServices",

)

if (currentTarget == null) {
    val artifacts = bootstrapTargets.map { target ->
        val archive = distributionRoot.resolve(target.loader)
            .resolve("DLC-Manager-bootstrap-${target.loader}-${target.minecraft}-${project.version}.jar")
        target to archive
    }
    bootstrapTargets.groupBy { it.loader }.forEach { (loader, targets) ->
        tasks.register("${loader}BootstrapJar") {
            group = "build"
            description = "Build all $loader early-loading bootstrap artifacts."
            dependsOn(targets.map { ":${it.node}:bootstrapJar" })
            outputs.files(artifacts.filter { it.first.loader == loader }.map { it.second })
        }
    }
    tasks.assemble { dependsOn(bootstrapTargets.map { ":${it.node}:bootstrapJar" }) }
    tasks.test {
        dependsOn(bootstrapTargets.map { ":${it.node}:test" })
    }
    tasks.register("prepareIdeSources") {
        dependsOn(bootstrapTargets.map { ":${it.node}:prepareIdeSources" })
    }
} else {
    val target = currentTarget
    val stonecutter = requireNotNull(stonecutterBuild)
    stonecutter.constants {
        put("forge", target.loader == "forge")
        put("neoforge", target.loader == "neoforge")
    }
    val launcher = sourceSets.create("launcher")
    launcher.java.setSrcDirs(listOf(layout.projectDirectory.dir("src/launcher/java")))
    stonecutter.tasks.configureSource(launcher)
    val launcherJson = configurations.create("launcherJson")
    launcher.compileClasspath += launcherJson
    val bootstrapLibraries = configurations.create("bootstrapLibraries")
    val neoForgeModLauncher = configurations.create("neoForgeModLauncher")
    val forgeLocatorApi = configurations.create("forgeLocatorApi")
    val neoForgeLocatorApi = configurations.create("neoForgeLocatorApi")
    neoForgeLocatorApi.extendsFrom(neoForgeModLauncher)
    neoForgeLocatorApi.attributes.attribute(org.gradle.api.attributes.java.TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 21)

    val targetJava = when (target.minecraft) {
        "26.1" -> 25
        "1.21.1" -> 21
        else -> 17
    }
    java.toolchain.languageVersion.set(JavaLanguageVersion.of(targetJava))
    configurations.compileClasspath {
        attributes.attribute(org.gradle.api.attributes.java.TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, targetJava)
    }
    configurations.runtimeClasspath {
        attributes.attribute(org.gradle.api.attributes.java.TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, targetJava)
    }
    configurations.testCompileClasspath {
        attributes.attribute(org.gradle.api.attributes.java.TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, targetJava)
    }
    configurations.testRuntimeClasspath {
        attributes.attribute(org.gradle.api.attributes.java.TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, targetJava)
    }

    configurations.named(launcher.compileClasspathConfigurationName) {
        extendsFrom(configurations.compileOnly.get())
        attributes.attribute(org.gradle.api.attributes.java.TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, targetJava)
    }

    tasks.named<JavaCompile>(launcher.compileJavaTaskName) {
        setSource(stonecutter.tasks.generatedSourcesDir.dir("launcher/java"))
        dependsOn("stonecutterGenerateLauncher")
        javaCompiler.set(javaToolchains.compilerFor { languageVersion.set(JavaLanguageVersion.of(targetJava)) })
        options.release.set(17)
    }
    tasks.matching { it.name == "compileLauncherKotlin" }.configureEach {
        dependsOn("stonecutterGenerateLauncher")
    }

    val syncSharedMainSources = tasks.register<Sync>("syncSharedMainSources") {
        val extension = if (kotlinEnabled) "kt" else "java"
        val sourceDirName = if (kotlinEnabled) "kotlin" else "java"
        val sourceRoot = managerRoot.resolve("src/main/$sourceDirName")
        from(sourceRoot) {
            include(sharedClasses.map { "com/cozooo/dlc_manager/$it.$extension" })
        }
        into(layout.buildDirectory.dir("generated/sources/sharedMain/$sourceDirName"))
    }

    sourceSets.main {
        compileClasspath += launcher.output
        runtimeClasspath += launcher.output
        if (kotlinEnabled) resources.srcDir(isolated.rootProject.projectDirectory.dir("src/kotlinRuntime/resources"))
        if (kotlinEnabled) {
            java.setSrcDirs(emptyList<String>())
        } else {
            java.srcDir(syncSharedMainSources)
            java.exclude("com/cozooo/dlc_manager/client/server/**")
        }
    }
    if (kotlinEnabled) {
        apply(plugin = "org.jetbrains.kotlin.jvm")
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            jvmToolchain(21)
            compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            val api = KotlinApi.fromVersion(kotlinStdlibVersion.substringBeforeLast('.'))
            if (api < KotlinApi.KOTLIN_2_1) {
                compilerOptions.apiVersion.set(KotlinApi.KOTLIN_2_1)
                compilerOptions.freeCompilerArgs.add("-Xsuppress-version-warnings")
            } else {
                compilerOptions.apiVersion.set(api.coerceAtLeast(KotlinApi.KOTLIN_2_2))
            }
            sourceSets.named("main") {
                kotlin.srcDir(syncSharedMainSources)
                kotlin.exclude("com/cozooo/dlc_manager/client/server/**")
            }
        }
        tasks.named("compileKotlin") {
            dependsOn(syncSharedMainSources)
        }
    } else {
        tasks.named("compileJava") {
            dependsOn(syncSharedMainSources)
        }
    }

    tasks.named<ProcessResources>("processResources") {
        from(managerRoot.resolve("src/main/resources/assets/dlc_manager/lang")) {
            include("en_us.json", "zh_cn.json")
            into("assets/dlc_manager/lang")
        }
        from(managerRoot.resolve("src/main/resources/META-INF/dlc-manager/dlc-definition.json")) {
            into("META-INF/dlc-manager")
            rename { "dlc-definition.json" }
        }
    }

    tasks.named<ProcessResources>(launcher.processResourcesTaskName) {
        from(managerRoot.resolve("src/main/resources/assets/dlc_manager/lang")) {
            include("en_us.json", "zh_cn.json")
            into("assets/dlc_manager/lang")
        }
    }

    val syncSharedTestSources = tasks.register<Sync>("syncSharedTestSources") {
        from(managerRoot.resolve("src/test/java")) {
            include("com/cozooo/dlc_manager/bootstrap/**")
            include("com/cozooo/dlc_bootstrap/launch/**")
        }
        into(layout.buildDirectory.dir("generated/sources/sharedTest/java"))
    }

    sourceSets.test {
        compileClasspath += launcher.output
        runtimeClasspath += launcher.output + launcherJson
        if (stonecutter.current.isActive) {
            java.srcDir(isolated.rootProject.projectDirectory.dir("src/test/java"))
        } else {
            java.srcDir(stonecutter.tasks.generatedSourcesDir.dir("test/java"))
            tasks.named(compileJavaTaskName) { dependsOn("stonecutterGenerateTest") }
        }
        java.srcDir(syncSharedTestSources)
    }

    tasks.register("prepareIdeSources") {
        dependsOn("stonecutterGenerateAll", syncSharedMainSources, syncSharedTestSources)
    }

    dependencies {
        val libs = (stonecutter as org.gradle.api.plugins.ExtensionAware)
            .extensions.getByType<org.gradle.accessors.dm.LibrariesForStonecutterLibs>()
        launcherJson(libs.gson)
        if (kotlinEnabled) {
            bootstrapLibraries("org.jetbrains.kotlin:kotlin-stdlib:$kotlinStdlibVersion") { isTransitive = false }
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:${managerProperties.getProperty("kotlin_coroutines_version")}")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json-jvm:${managerProperties.getProperty("kotlin_serialization_version")}")
        }
        if (kotlinEnabled && target.minecraft == "26.1") {
            bootstrapLibraries("org.jetbrains.kotlin:kotlin-reflect:$kotlinStdlibVersion") { isTransitive = false }
        }
        implementation("com.cozooo.dlc_manager:dlc_fileops_helper:${managerProperties.getProperty("file_ops_helper_version")}")
        implementation(libs.dclanguage)
        implementation(libs.gson)
        compileOnly(libs.modlauncher) { isTransitive = false }
        compileOnly(libs.securejarhandler) { isTransitive = false }
        testImplementation(libs.modlauncher) { isTransitive = false }
        testImplementation("org.junit.jupiter:junit-jupiter:${managerProperties.getProperty("junit_jupiter_version")}")
        testRuntimeOnly("org.junit.platform:junit-platform-launcher")
        if (target.loader == "forge") {
            compileOnly(libs.fmlloader) { isTransitive = false }
            compileOnly(libs.forgespi) { isTransitive = false }
            testRuntimeOnly(libs.fmlloader)
        } else {
            compileOnly(libs.neoforge.loader) { isTransitive = false }
            if (target.minecraft == "26.1") {
                compileOnly(variantOf(libs.neoforge.mergetool) { classifier("api") })
            }
        }
        forgeLocatorApi(libs.locator.fmlloader)
        forgeLocatorApi(libs.locator.forgespi)
        neoForgeLocatorApi(libs.locator.neoforge.loader) { isTransitive = false }
        neoForgeLocatorApi(libs.locator.securejarhandler) { isTransitive = false }
        neoForgeLocatorApi(libs.slf4j.api) { isTransitive = false }
        neoForgeModLauncher(libs.locator.modlauncher) { isTransitive = false }
    }

    val profileDir = layout.buildDirectory.dir("profiles")
    val runtimeServicesDir = layout.buildDirectory.dir("runtime-services")
    val runtimeServices = tasks.register<GenerateBootstrapRuntimeServicesTask>("runtimeServices") {
        outputDir.set(runtimeServicesDir)
    }
    val profileLoader = target.loader
    val profileMinecraft = target.minecraft
    val profileKotlinEnabled = kotlinEnabled
    val profileKotlinStdlibVersion = kotlinStdlibVersion
    val profileKotlinStdlibUpperBound = kotlinStdlibUpperBound
    val profileBootstrapLibraries = bootstrapLibraries
    val profile = tasks.register<GenerateBootstrapProfileTask>("profile") {
        loader.set(profileLoader)
        minecraft.set(profileMinecraft)
        kotlinEnabled.set(profileKotlinEnabled)
        kotlinStdlibVersion.set(profileKotlinStdlibVersion)
        kotlinStdlibUpperBound.set(profileKotlinStdlibUpperBound)
        this.bootstrapLibraries.from(profileBootstrapLibraries)
        outputDir.set(profileDir)
    }
    val runtimeJar = tasks.register<ShadowJar>("runtimeJar") {
        dependsOn(tasks.classes, profile, runtimeServices)
        from(sourceSets.main.get().output) {
            include("**/*.class", "**/*.kotlin_module", "META-INF/**", "assets/dlc_manager/lang/*.json")
        }
        from(profileDir)
        from(runtimeServicesDir)
        configurations = listOf(project.configurations.runtimeClasspath.get())
        dependencies {
            exclude(dependency("org.jetbrains.kotlin:.*"))
            exclude(dependency("org.jetbrains:annotations:.*"))
        }
        archiveFileName.set("DLC-Manager-runtime-${target.loader}-${target.minecraft}-${project.version}.jar")
        destinationDirectory.set(distributionRoot.resolve(target.loader))
        relocate("com.cozooo.dlc_manager", "com.cozooo.dlc_bootstrap.internal")
        relocate("com.cozooo.dlc_fileops_helper", "com.cozooo.dlc_bootstrap.internal.fileops_helper")
        relocate("com.cozooo.dclanguage", "com.cozooo.dlc_bootstrap.internal.dclanguage")
        relocate("com.google.gson", "com.cozooo.dlc_bootstrap.internal.gson")
        if (kotlinEnabled) {
            relocate("kotlinx.coroutines", "com.cozooo.dlc_bootstrap.internal.coroutines")
            relocate("kotlinx.serialization", "com.cozooo.dlc_bootstrap.internal.serialization")
        }
        exclude("META-INF/jarjar/**", "META-INF/versions/**", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "module-info.class", "org/jetbrains/annotations/**")
    }
    val launcherJar = tasks.register<ShadowJar>("launcherJar") {
        dependsOn(launcher.classesTaskName)
        configurations = listOf(launcherJson)
        relocate("com.google.gson", "com.cozooo.dlc_bootstrap.launch.internal.gson")
        exclude("META-INF/versions/**", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "module-info.class")
        from(launcher.output) {
            include("**/*.class", "assets/dlc_manager/lang/*.json")
        }
        archiveFileName.set("bootstrap-launcher.jar")
        destinationDirectory.set(layout.buildDirectory.dir("launcher"))
    }
    val bootstrapJar = tasks.register<org.gradle.jvm.tasks.Jar>("bootstrapJar") {
        dependsOn(launcherJar, runtimeJar, profile)
        from(zipTree(launcherJar.flatMap { it.archiveFile })) {
            exclude("META-INF/MANIFEST.MF", "META-INF/dlc-manager/LICENSE")
        }
        from(profileDir)
        from(isolated.rootProject.projectDirectory.dir("src/main/resources")) { include("META-INF/dlc-manager/licenses/**") }
        if (kotlinEnabled) from(isolated.rootProject.projectDirectory.dir("src/kotlinRuntime/resources"))
        from(runtimeJar.flatMap { it.archiveFile }) {
            into("META-INF/dlc-manager")
            rename { "early.jar" }
        }
        from(bootstrapLibraries) { into("META-INF/jarjar") }
        exclude("**/${if (target.loader == "forge") "DlcNeoForgePayloadBridge" else "DlcForgePayloadBridge"}*.class")
        archiveFileName.set("DLC-Manager-bootstrap-${target.loader}-${target.minecraft}-${project.version}.jar")
        destinationDirectory.set(distributionRoot.resolve(target.loader))
        manifest.attributes("FMLModType" to "LIBRARY", "Automatic-Module-Name" to "dlc.manager.bootstrap.${target.loader}")
    }

    tasks.withType<org.gradle.jvm.tasks.Jar>().configureEach {
        from(managerRoot.resolve("LICENSE")) { into("META-INF/dlc-manager") }
    }
    tasks.shadowJar { enabled = false }
    tasks.assemble { dependsOn(bootstrapJar) }
    val testArtifactProperties = bootstrapTargets.associate { candidate ->
        val propertyName = when (candidate.loader to candidate.minecraft) {
            "forge" to "1.20.1" -> "forgeBootstrapJar"
            "neoforge" to "1.21.1" -> "neoforgeBootstrapJar"
            else -> "${candidate.loader}BootstrapJar${candidate.minecraft.replace(".", "_")}Artifact"
        }
        val artifactPath = distributionRoot.resolve(candidate.loader)
            .resolve("DLC-Manager-bootstrap-${candidate.loader}-${candidate.minecraft}-${project.version}.jar")
            .absolutePath
        propertyName to artifactPath
    }
    tasks.test {
        useJUnitPlatform()
        systemProperty("java.awt.headless", "true")
        systemProperty("apple.awt.UIElement", "true")
        maxParallelForks = 1
        forkEvery = 0
        usesService(dlcBootstrapTestExecutionService)
        jvmArgs("--add-opens=java.base/java.lang.invoke=ALL-UNNAMED")
        javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
        jvmArgumentProviders.add(
            BootstrapTestJvmArgsProvider(
                bootstrapTestTarget = target.node,
                minecraftVersion = target.minecraft,
                bootstrapLibraries = objects.fileCollection().from(bootstrapLibraries),
                neoForgeModLauncher = objects.fileCollection().from(neoForgeModLauncher),
                forgeLocatorApi = objects.fileCollection().from(forgeLocatorApi),
                neoForgeLocatorApi = objects.fileCollection().from(neoForgeLocatorApi),
                artifactProperties = testArtifactProperties,
            )
        )
        dependsOn(bootstrapTargets.map { ":${it.node}:bootstrapJar" })
    }
}
