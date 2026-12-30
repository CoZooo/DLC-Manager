import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.internal.jvm.inspection.JavaInstallationRegistry
import org.gradle.jvm.toolchain.internal.SpecificInstallationToolchainSpec
import org.gradle.jvm.tasks.Jar
import dev.nucleusframework.desktop.application.dsl.GraalvmChannel
import dev.nucleusframework.desktop.application.dsl.GraalvmDistribution
import dev.nucleusframework.desktop.application.dsl.NativeImageMarch
import dev.nucleusframework.desktop.application.dsl.NativeImageOptimization
import dev.nucleusframework.desktop.application.dsl.TargetFormat
import dev.nucleusframework.desktop.application.tasks.AbstractCheckNativeDistributionRuntime
import dev.nucleusframework.desktop.application.tasks.AbstractJLinkTask
import dev.nucleusframework.desktop.application.tasks.AbstractJPackageTask
import dev.nucleusframework.desktop.application.tasks.AbstractJvmToolOperationTask
import dev.nucleusframework.desktop.application.tasks.AbstractProguardTask
import org.jetbrains.compose.reload.gradle.AbstractComposeHotRun
import org.jetbrains.compose.reload.gradle.ComposeHotRun
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.Properties
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator

plugins {
    idea
    kotlin("jvm")
    kotlin("plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("dev.nucleusframework")
}

val managerDir = layout.projectDirectory.dir("../..")
val rootProperties = Properties().apply {
    managerDir.file("gradle.properties").asFile.inputStream().use(::load)
}
val appVersion = providers.gradleProperty("mod_version").orElse(rootProperties.getProperty("mod_version") ?: "0.0.0").get()
val fileOpsHelperVersion = rootProperties.getProperty("file_ops_helper_version").orEmpty()
val nativeAppVersion = Regex("""^(\d+)\.(\d+)\.(\d+)(?:[-+][0-9A-Za-z.+-]+)?$""")
    .matchEntire(appVersion)?.groupValues?.drop(1)?.joinToString(".") { it.toInt().toString() }
    ?: error("Installer versions require major.minor.patch, optionally followed by a prerelease suffix: $appVersion")

val composeVersion = "1.13.0"
val nucleusVersion = "3.0.9"
val coroutinesVersion = "1.11.0"
val serializationVersion = "1.13.0"
val ktorVersion = "3.6.3"

val hostOs = System.getProperty("os.name", "").lowercase(Locale.ROOT).let {
    when {
        it.contains("windows") -> "windows"
        it.contains("mac") -> "mac"
        it.contains("linux") -> "linux"
        else -> "unsupported"
    }
}
fun desktopArch(value: String) = when (val arch = value.lowercase(Locale.ROOT)) {
    "aarch64", "arm64" -> "aarch64"
    "amd64", "x86_64" -> "x64"
    else -> arch
}
val hostArch = desktopArch(System.getProperty("os.arch", ""))
val nucleusTargetDir = when ("$hostOs-$hostArch") {
    "mac-aarch64" -> "darwin-aarch64"
    "mac-x64" -> "darwin-x64"
    "windows-x64" -> "win32-x64"
    "windows-aarch64" -> "win32-aarch64"
    "linux-x64" -> "linux-x64"
    "linux-aarch64" -> "linux-aarch64"
    else -> null
}

interface DesktopJavaInstallations {
    @get:Inject val registry: JavaInstallationRegistry
}

data class DesktopJava(val home: File, val version: Runtime.Version, val vendor: String, val priority: Int, val build: Int) {
    val channel = when {
        version.pre().isPresent -> 0
        (version.feature() - 17) % 4 == 0 -> 2
        else -> 1
    }

    fun tool(name: String): File = home.resolve("bin/$name" + if (File.separatorChar == '\\') ".exe" else "")
}

fun desktopJava(home: File): DesktopJava? {
    val release = home.resolve("release")
    if (!release.isFile) return null
    val properties = Properties().apply { release.inputStream().use(::load) }
    fun field(name: String) = properties.getProperty(name, "").removeSurrounding("\"")
    if (desktopArch(field("OS_ARCH")) != hostArch) return null
    val version = runCatching { Runtime.Version.parse(field("JAVA_VERSION")) }.getOrNull() ?: return null
    if (version.feature() < 17) return null
    val vendor = field("IMPLEMENTOR")
    val priority = when {
        field("GRAALVM_VERSION").isNotBlank() || vendor.contains("GraalVM", true) -> 5
        vendor.contains("JetBrains", true) -> 4
        vendor.contains("Azul", true) -> 3
        vendor.contains("Oracle", true) -> 2
        vendor.contains("Eclipse Adoptium", true) -> 1
        else -> 0
    }
    val build = field("JAVA_RUNTIME_VERSION").substringAfter('+', "").takeWhile(Char::isDigit).toIntOrNull() ?: 0
    return DesktopJava(home, version, vendor, priority, build).takeIf { it.tool("java").canExecute() }
}

val desktopOverride = providers.gradleProperty("desktopJavaHome")
    .orElse(providers.environmentVariable("DLC_DESKTOP_JAVA_HOME"))
    .orNull?.takeIf { it.isNotBlank() }?.let { path ->
        requireNotNull(desktopJava(file(path))) { "Expected Java 17+ for $hostArch: $path" }
    }
val desktopJavas = if (desktopOverride != null) listOf(desktopOverride) else {
    objects.newInstance<DesktopJavaInstallations>().registry.toolchains()
        .filter { it.metadata.isValidInstallation }
        .mapNotNull { desktopJava(it.metadata.javaHome.toFile()) }
        .sortedWith(compareByDescending<DesktopJava> { it.channel }
            .thenByDescending { it.version.feature() }
            .thenByDescending { it.priority }
            .thenByDescending { it.version }
            .thenByDescending { it.build })
}
val runtimeJava = desktopJavas.firstOrNull() ?: error("Desktop requires Java 17+ for $hostArch")
val packagingJava = desktopJavas.firstOrNull { jdk ->
    (hostOs != "mac" || !jdk.vendor.equals("Homebrew", true)) &&
        jdk.tool("jlink").canExecute() && jdk.tool("jpackage").canExecute()
} ?: runtimeJava
val desktopMainClass = "com.cozooo.dlc_manager.app.MainKt"

val appJvmArgs = buildList {
    add("-Dfile.encoding=UTF-8")
    add("-Dnucleus.optimization.idleGc=true")
    add("-Dnucleus.tao.partialRedraw=true")
    if (hostOs == "mac") {
        add("-XstartOnFirstThread")
    }
}

version = appVersion
layout.buildDirectory.set(managerDir.dir("build/dlc-desktop-manager"))

val sharedKotlin = tasks.register<Sync>("syncSharedKotlin") {
    from(managerDir.dir("src/main/kotlin/com/cozooo/dlc_manager")) {
        include("core/*.kt", "platform/DlcPlatformServices.kt", "platform/PlatformServices.kt", "sync/**")
        include(
            "bootstrap/DlcDistributionPaths.kt",
            "bootstrap/DlcEarlyInstaller.kt",
            "bootstrap/DlcBootstrapI18n.kt",
            "bootstrap/DlcModpackAutoUpdater.kt",
        )
        include("client/core/DlcZipUtil.kt")
        for (area in listOf(
            "download",
            "helper",
            "notice",
            "pack",
            "preset",
            "remote",
            "required",
            "selfupdate",
            "server",
            "sync",
            "update",
        )) {
            include("client/$area/*.kt")
        }
        exclude(
            "**/DlcNoticeManager.kt",
            "**/DlcRemoteManager.kt",
            "**/DlcRequiredManager.kt",
            "**/DlcUpdateClient.kt",
        )
        into("com/cozooo/dlc_manager")
    }
    into(layout.buildDirectory.dir("generated/sources/shared"))
}

val generateModLookup = tasks.register("generateModLookup") {
    val localSettings = layout.projectDirectory.file("mod-lookup.properties").asFile
    val keys = listOf(
        "MOD_INDEX_URL",
        "MOD_SEARCH_API_BASE",
        "MOD_SEARCH_API_KEY",
        "MOD_SEARCH_AUTH_MODE",
        "MOD_SEARCH_AUTH_HEADER",
        "MOD_SEARCH_AUTH_QUERY_PARAM",
    )
    val outputDir = layout.buildDirectory.dir("generated/sources/modLookup/kotlin")
    inputs.files(localSettings).optional()
    keys.forEach { name ->
        inputs.property(
            name,
            providers.environmentVariable(name).orElse("").map {
                MessageDigest.getInstance("SHA-256").digest(it.toByteArray())
            },
        )
    }
    outputs.dir(outputDir)
    doLast {
        val fileProps = Properties()
        if (localSettings.isFile) {
            localSettings.reader(Charsets.UTF_8).use(fileProps::load)
        }
        val settings = Properties()
        for (name in keys) {
            val value = if (localSettings.isFile) fileProps.getProperty(name) else System.getenv(name)
            if (!value.isNullOrBlank()) settings.setProperty(name, value)
        }
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val raw = ByteArrayOutputStream().apply { settings.store(this, null) }.toByteArray()
        val encrypted = Base64.getEncoder().encodeToString(cipher.doFinal(raw))
        val targetDir = outputDir.get().asFile
        targetDir.deleteRecursively()
        val target = outputDir.get().file("com/cozooo/dlc_manager/author/ModLookupData.kt").asFile
        target.parentFile.mkdirs()
        val keyBytes = key.encoded.joinToString(", ") { it.toString() }
        val ivBytes = cipher.iv.joinToString(", ") { it.toString() }
        target.writeText(
            """
            package com.cozooo.dlc_manager.author

            internal object ModLookupData {
                val key: ByteArray = byteArrayOf($keyBytes)
                val iv: ByteArray = byteArrayOf($ivBytes)
                const val data: String = "$encrypted"
            }
            """.trimIndent() + "\n",
        )
    }
}

val prepareIdeSources = tasks.register("prepareIdeSources") {
    group = "ide"
    dependsOn(sharedKotlin, generateModLookup)
}

tasks.matching { it.name == "prepareKotlinBuildScriptModel" }.configureEach {
    dependsOn(prepareIdeSources)
}

apply(from = managerDir.file("gradle/languages.gradle.kts"))

val dcEditorDir = layout.projectDirectory.dir("../dc-editor").asFile
val dcEditorDist = layout.buildDirectory.dir("dc-editor-frontend")
val buildDcEditorFrontend = tasks.register<Exec>("buildDcEditorFrontend") {
    group = "build"
    description = "Build the DC Editor frontend for the embedded author tools WebView."
    workingDir(dcEditorDir)
    inputs.files(
        fileTree(dcEditorDir.resolve("src")),
        fileTree(dcEditorDir.resolve("public")),
        dcEditorDir.resolve("package.json"),
        dcEditorDir.resolve("package-lock.json"),
        dcEditorDir.resolve("index.html"),
        dcEditorDir.resolve("vite.config.ts"),
        dcEditorDir.resolve("tsconfig.json"),
        dcEditorDir.resolve("tsconfig.node.json"),
        fileTree(layout.projectDirectory.dir("../dclanguage/js").asFile),
        managerDir.file("src/main/resources/META-INF/dlc-manager/dlc-definition.json").asFile,
    )
    outputs.dir(dcEditorDist)
    environment("DC_EDITOR_EMBEDDED", "true")
    val npm = if (hostOs == "windows") "npm.cmd" else "npm"
    val searchPath = providers.environmentVariable("PATH").orElse("").get()
    val paths = searchPath.split(File.pathSeparator).filter { File(it).isAbsolute } +
        if (hostOs == "mac") listOf("/opt/homebrew/bin", "/usr/local/bin") else emptyList()
    val npmFile = paths.asSequence().map { File(it, npm) }.firstOrNull { it.isFile && it.canExecute() }
    if (npmFile != null && hostOs == "mac") environment("PATH", npmFile.parent + File.pathSeparator + searchPath)
    commandLine(
        npmFile?.absolutePath ?: npm,
        "run",
        "build",
        "--",
        "--outDir",
        dcEditorDist.get().asFile.absolutePath,
        "--emptyOutDir",
    )
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
    sourceSets.main {
        kotlin.setSrcDirs(listOf(layout.projectDirectory.dir("src/main/kotlin")))
        kotlin.srcDir(sharedKotlin)
        kotlin.srcDir(generateModLookup)
    }
    sourceSets.test {
        kotlin.setSrcDirs(listOf(layout.projectDirectory.dir("src/test/kotlin")))
    }
}

idea.module {
    sourceDirs = kotlin.sourceSets.main.get().kotlin.srcDirs
    testSources.setFrom(kotlin.sourceSets.test.get().kotlin.srcDirs)
    val generated = layout.buildDirectory.dir("generated").get().asFile
    sourceDirs.filterTo(generatedSourceDirs) { it.startsWith(generated) }
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(buildDcEditorFrontend)
    exclude("**/mod-lookup.properties")
    from(tasks.named("mergeLanguages")) {
        into("assets/dlc_manager/lang")
    }
    from(dcEditorDist) {
        into("author-tools/dc-editor")
        exclude("assets/NotoSansSC-*.ttf", "assets/JetbrainsMono-*.ttf", "favicon.png")
    }
    from(managerDir.file("src/main/resources/META-INF/dlc-manager/dlc-definition.json")) {
        into("META-INF/dlc-manager")
    }
    from(managerDir.file("LICENSE")) {
        into("META-INF/dlc-manager")
    }
}

tasks.withType<Jar>().configureEach {
    includeEmptyDirs = false
    exclude("**/mod-lookup.properties", "rebel.xml")
}

configurations.runtimeClasspath.configure {
    exclude(group = "org.jetbrains.compose.material", module = "material")
    exclude(group = "dev.nucleusframework", module = "nucleus.spellcheck")
    if (hostOs != "windows") {
        exclude(group = "dev.nucleusframework", module = "nucleus.angle-natives")
    }
    if (hostOs != "mac") {
        exclude(group = "dev.nucleusframework", module = "nucleus.menu-macos")
        exclude(group = "dev.nucleusframework", module = "nucleus.sf-symbols")
    }
}

dependencies {
    implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
    implementation("org.jetbrains.compose.ui:ui:$composeVersion")
    implementation("org.jetbrains.compose.material3:material3:$composeVersion")
    implementation("dev.nucleusframework:nucleus.nucleus-application:$nucleusVersion")
    implementation("dev.nucleusframework:nucleus.webview:$nucleusVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutinesVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:$serializationVersion")
    implementation("io.ktor:ktor-client-okhttp-jvm:$ktorVersion")
    implementation("com.cozooo.dlc_manager:dlc_fileops_helper:$fileOpsHelperVersion")
    implementation("com.cozooo:dclanguage:0.2.1")
    implementation("com.electronwill.night-config:toml:3.8.3")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("org.commonmark:commonmark:0.21.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.21.0")

    testImplementation(kotlin("test-junit5"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutinesVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    executable = runtimeJava.tool("java").absolutePath
    jvmArgs("-Dfile.encoding=UTF-8")
}

tasks.withType<JavaExec>().configureEach {
    jvmArgs(appJvmArgs)
    if (this is AbstractComposeHotRun) jvmArgs("--enable-native-access=ALL-UNNAMED")
}

tasks.withType<ComposeHotRun>().configureEach {
    isAutoReloadEnabled.set(true)
    if (desktopOverride != null && !providers.gradleProperty("compose.reload.jbr.binary").isPresent) {
        javaLauncher.set(javaToolchains.launcherFor(objects.newInstance<SpecificInstallationToolchainSpec>(desktopOverride.home)))
    }
}

// 并行构建会原地改写 JAR，已启动的 JVM 还在用旧的 ZIP 索引。
abstract class DesktopRunJars : BuildService<BuildServiceParameters.None>, AutoCloseable {
    private val directory = Files.createTempDirectory("dlc-desktop-run-").toFile()

    fun snapshot(entry: File, buildRoot: File): File {
        if (!entry.startsWith(buildRoot) || entry.extension != "jar") return entry
        return entry.copyTo(directory.resolve(entry.relativeTo(buildRoot)))
    }

    override fun close() {
        directory.deleteRecursively()
    }
}

tasks.withType<JavaExec>().matching { it.name == "run" || it.name == "runRelease" }.configureEach {
    val runJars = gradle.sharedServices.registerIfAbsent("desktopJars-$name", DesktopRunJars::class.java) {}
    val buildRoot = layout.buildDirectory.get().asFile
    val launchClasspath = objects.fileCollection()
    usesService(runJars)
    doFirst {
        val exec = this as JavaExec
        val snapshot = runJars.get()
        exec.setClasspath(launchClasspath.from(exec.classpath.files.map { snapshot.snapshot(it, buildRoot) }))
    }
}

val stripNonTargetNatives = tasks.register("stripNonTargetNatives") {
    val runtimeFiles = files(configurations.runtimeClasspath)
    val outputDir = layout.buildDirectory.dir("stripped-runtime-jars")
    val targetPlatform = nucleusTargetDir
    inputs.files(runtimeFiles)
    inputs.property("nucleusTargetDir", targetPlatform.orEmpty())
    outputs.dir(outputDir)

    doLast {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()

        fun shouldStrip(entryName: String): Boolean {
            if (targetPlatform != null && entryName.startsWith("nucleus/native/")) {
                val rest = entryName.removePrefix("nucleus/native/")
                val slash = rest.indexOf('/')
                val platform = if (slash >= 0) rest.substring(0, slash) else rest
                if (platform.isNotEmpty() && platform != targetPlatform) return true
            }
            return false
        }

        val jarFiles = runtimeFiles.files.filter { it.isFile && it.name.endsWith(".jar", ignoreCase = true) }
        val nameCounts = jarFiles.groupingBy { it.name }.eachCount()
        fun uniqueTarget(jar: File): File {
            if ((nameCounts[jar.name] ?: 0) <= 1) return File(out, jar.name)
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(jar.absolutePath.toByteArray(Charsets.UTF_8))
                .take(4)
                .joinToString("") { "%02x".format(it) }
            return File(out, "${jar.nameWithoutExtension}-$hash.jar")
        }

        for (jar in jarFiles) {
            val target = uniqueTarget(jar)
            var isSigned = false
            var hasStrippable = false
            ZipFile(jar).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    val upper = name.uppercase(Locale.ROOT)
                    if (upper.startsWith("META-INF/") &&
                        (upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC"))
                    ) {
                        isSigned = true
                    }
                    if (shouldStrip(name)) {
                        hasStrippable = true
                    }
                }
                if (isSigned || !hasStrippable) {
                    jar.copyTo(target, overwrite = true)
                } else {
                    ZipOutputStream(target.outputStream().buffered()).use { zos ->
                        val copyEntries = zip.entries()
                        while (copyEntries.hasMoreElements()) {
                            val entry = copyEntries.nextElement()
                            if (shouldStrip(entry.name)) continue
                            val outEntry = ZipEntry(entry.name).apply {
                                time = entry.time
                            }
                            zos.putNextEntry(outEntry)
                            if (!entry.isDirectory) {
                                zip.getInputStream(entry).use { it.copyTo(zos) }
                            }
                            zos.closeEntry()
                        }
                    }
                }
            }
        }
    }
}

val runtimeCompressionArg = if (packagingJava.version.feature() >= 21) "--compress=zip-9" else "--compress=2"
tasks.withType<AbstractJLinkTask>().configureEach {
    stripJreFonts.set(true)
    freeArgs.add(runtimeCompressionArg)
}

nucleus {
    application {
        javaHome = runtimeJava.home.absolutePath
        mainClass = desktopMainClass
        jvmArgs(*appJvmArgs.toTypedArray())
        graalvm {
            isEnabled.set(true)
            imageName.set("dlc-manager")
            march.set(NativeImageMarch.COMPATIBILITY)
            optimization.set(NativeImageOptimization.SIZE)
            nativeImageConfigBaseDir.set(layout.projectDirectory.dir("packaging/graalvm"))
            buildArgs.add("--enable-url-protocols=http,https")
            toolchain {
                channel.set(GraalvmChannel.LTS)
                distribution.set(providers.gradleProperty("desktopGraalvmDistribution")
                    .map { GraalvmDistribution.valueOf(it.uppercase(Locale.ROOT)) }
                    .orElse(GraalvmDistribution.COMMUNITY))
            }
        }
        nucleusOptimization {
            partialRedraw = true
            idleGc = true
            compactHeap = true
            mallocArenas = true
            serialGc = false
            lastJdk = false
            singleJar = false
        }
        buildTypes.release.proguard {
            isEnabled.set(true)
            obfuscate.set(false)
            optimize.set(true)
            joinOutputJars.set(false)
            configurationFiles.from(project.file("proguard-rules.pro"))
        }
        nativeDistributions {
            stripJreFonts = true
            cleanupNativeLibs = true
            targetFormats(
                TargetFormat.Dmg,
                TargetFormat.Pkg,
                TargetFormat.Exe,
                TargetFormat.Msi,
                TargetFormat.Deb,
                TargetFormat.Rpm,
            )
            packageName = "DLC Manager"
            packageVersion = nativeAppVersion
            vendor = "CoZooo"
            description = "DLC Manager External Manager"
            copyright = "CoZooo"
            modules(
                "java.base",
                "java.desktop",
                "java.datatransfer",
                "java.logging",
                "jdk.httpserver",
                "jdk.crypto.ec",
                "jdk.unsupported",
            )
            macOS {
                bundleID = "com.cozooo.dlcmanager"
                iconFile.set(layout.projectDirectory.file("packaging/icons/icon.icns"))
            }
            windows {
                iconFile.set(layout.projectDirectory.file("packaging/icons/icon.ico"))
                dirChooser = true
                menu = true
                menuGroup = "DLC Manager"
                shortcut = true
                upgradeUuid = UUID.nameUUIDFromBytes("com.cozooo.dlcmanager".toByteArray(Charsets.UTF_8)).toString()
            }
            linux {
                iconFile.set(layout.projectDirectory.file("src/main/resources/assets/dlc_manager/textures/gui/icon.png"))
                packageName = "dlc-manager"
                shortcut = true
            }
        }
    }
}

afterEvaluate {
    if (runtimeJava != packagingJava) {
        val jdk = packagingJava.home.absolutePath
        tasks.withType<AbstractCheckNativeDistributionRuntime>().configureEach { jdkHome.set(jdk) }
        tasks.withType<AbstractJvmToolOperationTask>().configureEach { javaHome.set(jdk) }
        tasks.withType<AbstractProguardTask>().configureEach { javaHome.set(jdk) }
    }
    tasks.named<Jar>("packageReleaseUberJarForCurrentOS") {
        manifest.attributes("Enable-Native-Access" to "ALL-UNNAMED")
        destinationDirectory.set(layout.buildDirectory.dir("portable"))
        archiveFileName.set("dlc-desktop-manager-$appVersion-$hostOs-$hostArch.jar")
        exclude("META-INF/native-image/**", "META-INF/proguard/**", "META-INF/*.kotlin_module")
    }
    tasks.withType<AbstractProguardTask>().configureEach {
        dependsOn(stripNonTargetNatives, tasks.jar)
        inputFiles.setFrom(
            tasks.jar.flatMap { it.archiveFile },
            stripNonTargetNatives.map { fileTree(it.outputs.files.singleFile) },
        )
    }
    tasks.withType<AbstractJPackageTask>().configureEach {
        if (!name.contains("Release")) {
            dependsOn(stripNonTargetNatives, tasks.jar)
            files.setFrom(
                tasks.jar.flatMap { it.archiveFile },
                stripNonTargetNatives.map { fileTree(it.outputs.files.singleFile) },
            )
        }
    }
}

tasks.register("packagePortableJar") {
    group = "distribution"
    description = "Build a single JAR for the current OS and CPU, using an installed Java 17+ runtime."
    dependsOn("packageReleaseUberJarForCurrentOS")
}

apply(from = "packaging/portable/portable.gradle.kts")
