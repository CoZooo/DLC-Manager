import org.gradle.jvm.tasks.Jar

val portableSources = layout.projectDirectory.dir("packaging/portable")
val packageOutput = layout.buildDirectory.dir("portable-desktop")
val python = providers.gradleProperty("desktopPython")
    .orElse(if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3")

afterEvaluate {
    val jarFile = tasks.named<Jar>("packageReleaseUberJarForCurrentOS").flatMap { it.archiveFile }
    tasks.register<Exec>("packagePortableDesktop") {
        group = "distribution"
        description = "Build the desktop launcher for macOS or Windows using the player's installed Java runtime."
        dependsOn("packagePortableJar")
        inputs.file(jarFile)
        inputs.files(portableSources.asFileTree.matching { include("*.c", "*.h", "*.m", "*.py") })
        inputs.dir(layout.projectDirectory.dir("packaging/icons"))
        outputs.dir(packageOutput)
        commandLine(python.get(), portableSources.file("build.py").asFile,
            "--jar", jarFile.get().asFile, "--output", packageOutput.get().asFile)
    }
}
