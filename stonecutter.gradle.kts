plugins {
    id("dev.kikugie.stonecutter")
    id("gg.meza.stonecraft")
    idea
}
stonecutter active "1.20.1-forge"

apply(from = "gradle/languages.gradle.kts")

idea.module {
    excludeDirs.addAll(listOf(file("legacy"), file("output"), file("run")))
}

val activeNode = (stonecutter.active ?: stonecutter.vcsVersion).project

tasks.register("compileActiveKotlin") {
    group = "build"
    description = "Compile the active Minecraft node's Kotlin sources."
    dependsOn(":$activeNode:compileKotlin")
}

tasks.register("testActive") {
    group = "verification"
    description = "Run the active Minecraft node's unit tests."
    dependsOn(":$activeNode:test")
}

val prepareIdeSources = tasks.register("prepareIdeSources") {
    group = "ide"
    description = "Prepare the Kotlin sources used by the IDE across all loaded nodes."
    dependsOn(stonecutter.versions.map { ":${it.project}:stonecutterGenerateAll" })
    dependsOn(gradle.includedBuild("dlcBootstrap").task(":prepareIdeSources"))
    dependsOn(gradle.includedBuild("dlcDesktopManager").task(":prepareIdeSources"))
}

tasks.matching { it.name == "prepareKotlinBuildScriptModel" }.configureEach {
    dependsOn(prepareIdeSources)
}
