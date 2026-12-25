import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JvmVendorSpec
import org.gradle.jvm.tasks.Jar
import dev.nucleusframework.desktop.application.dsl.GraalvmChannel
import dev.nucleusframework.desktop.application.dsl.GraalvmDistribution
import dev.nucleusframework.desktop.application.dsl.NativeImageMarch
import dev.nucleusframework.desktop.application.dsl.NativeImageOptimization
import dev.nucleusframework.desktop.application.dsl.TargetFormat
import dev.nucleusframework.desktop.application.tasks.AbstractJLinkTask
import dev.nucleusframework.desktop.application.tasks.AbstractJPackageTask
import dev.nucleusframework.desktop.application.tasks.AbstractProguardTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.ByteArrayOutputStream
import java.io.File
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
    id("org.jetbrains.kotlin.plugin.compose")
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
val hostArch = when (val arch = System.getProperty("os.arch", "").lowercase(Locale.ROOT)) {
    "aarch64", "arm64" -> "aarch64"
    "amd64", "x86_64" -> "x64"
    else -> arch
}
val nucleusTargetDir = when ("$hostOs-$hostArch") {
    "mac-aarch64" -> "darwin-aarch64"
    "mac-x64" -> "darwin-x64"
    "windows-x64" -> "win32-x64"
    "windows-aarch64" -> "win32-aarch64"
    "linux-x64" -> "linux-x64"
    "linux-aarch64" -> "linux-aarch64"
    else -> null
}

fun hasJvmciCompiler(home: File): Boolean =
    File(home, "lib/libjvmcicompiler.dylib").exists() ||
        File(home, "lib/libjvmcicompiler.so").exists() ||
        File(home, "bin/jvmcicompiler.dll").exists()

fun resolveRuntimeJavaHome(): File {
    val override = providers.gradleProperty("desktopJavaHome")
        .orElse(providers.environmentVariable("DLC_DESKTOP_JAVA_HOME"))
        .orNull
        ?.takeIf { it.isNotBlank() }
    if (override != null) {
        return File(override)
    }
    val candidates = listOf(
        runCatching {
            javaToolchains.launcherFor {
                languageVersion.set(JavaLanguageVersion.of(17))
                vendor.set(JvmVendorSpec.ADOPTIUM)
            }.get().metadata.installationPath.asFile
        }.getOrNull(),
        runCatching {
            javaToolchains.launcherFor {
                languageVersion.set(JavaLanguageVersion.of(17))
                vendor.set(JvmVendorSpec.AZUL)
            }.get().metadata.installationPath.asFile
        }.getOrNull(),
        runCatching {
            javaToolchains.launcherFor {
                languageVersion.set(JavaLanguageVersion.of(17))
            }.get().metadata.installationPath.asFile
        }.getOrNull(),
    ).filterNotNull()
    return candidates.firstOrNull { !hasJvmciCompiler(it) }
        ?: candidates.firstOrNull()
        ?: File(System.getProperty("java.home"))
}

fun javaMajorVersion(home: File): Int {
    val release = File(home, "release")
    if (release.isFile) {
        val match = Regex("""^JAVA_VERSION="(\d+)""", RegexOption.MULTILINE).find(release.readText())
        if (match != null) return match.groupValues[1].toInt()
    }
    return 17
}

val runtimeJavaHome = resolveRuntimeJavaHome()
val runtimeJavaMajor = javaMajorVersion(runtimeJavaHome)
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

val mergeLanguages = tasks.register("mergeLanguages") {
    val sharedDir = managerDir.dir("src/main/resources/assets/dlc_manager/lang").asFile
    val localDir = layout.projectDirectory.dir("src/main/resources/assets/dlc_manager/lang").asFile
    val languages = listOf("en_us", "zh_cn")
    val outputDir = layout.buildDirectory.dir("generated/resources/lang")
    inputs.files(languages.flatMap { listOf(sharedDir.resolve("$it.json"), localDir.resolve("$it.json")) })
    outputs.dir(outputDir)
    doLast {
        val dir = outputDir.get().asFile.apply { mkdirs() }
        languages.forEach { lang ->
            @Suppress("UNCHECKED_CAST")
            val local = JsonSlurper().parse(localDir.resolve("$lang.json")) as Map<String, Any?>
            @Suppress("UNCHECKED_CAST")
            val shared = JsonSlurper().parse(sharedDir.resolve("$lang.json")) as Map<String, Any?>
            val merged = LinkedHashMap<String, Any?>(local)
            shared.forEach { (k, v) ->
                if (k.startsWith("dlc_manager.bootstrap.")) {
                    merged[k] = v
                }
            }
            dir.resolve("$lang.json").writeText(JsonOutput.prettyPrint(JsonOutput.toJson(merged)) + "\n")
        }
    }
}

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
    commandLine(
        if (hostOs == "windows") "npm.cmd" else "npm",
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

sourceSets.main {
    resources.exclude("assets/dlc_manager/lang/en_us.json", "assets/dlc_manager/lang/zh_cn.json")
}

idea.module {
    sourceDirs = kotlin.sourceSets.main.get().kotlin.srcDirs
    testSources.setFrom(kotlin.sourceSets.test.get().kotlin.srcDirs)
    val generated = layout.buildDirectory.dir("generated").get().asFile
    sourceDirs.filterTo(generatedSourceDirs) { it.startsWith(generated) }
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(mergeLanguages, buildDcEditorFrontend)
    exclude("**/mod-lookup.properties")
    from(mergeLanguages) {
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
    implementation("com.cozooo:dclanguage:0.2.0")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("org.commonmark:commonmark:0.21.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.21.0")

    testImplementation(kotlin("test-junit5"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutinesVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("-Dfile.encoding=UTF-8")
}

tasks.withType<JavaExec>().configureEach {
    jvmArgs(appJvmArgs)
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

val runtimeCompressionArg = if (runtimeJavaMajor >= 21) "--compress=zip-9" else "--compress=2"
tasks.withType<AbstractJLinkTask>().configureEach {
    stripJreFonts.set(true)
    freeArgs.add(runtimeCompressionArg)
}

nucleus {
    application {
        javaHome = runtimeJavaHome.absolutePath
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
    tasks.named<Jar>("packageReleaseUberJarForCurrentOS") {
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
