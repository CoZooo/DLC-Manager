stonecutter active "1.20.1-forge"

apply(from = "../../gradle/languages.gradle.kts")

tasks.matching { it.name == "prepareKotlinBuildScriptModel" }.configureEach {
    dependsOn("prepareIdeSources")
}
