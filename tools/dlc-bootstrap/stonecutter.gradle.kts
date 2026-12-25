stonecutter active "1.20.1-forge"

tasks.matching { it.name == "prepareKotlinBuildScriptModel" }.configureEach {
    dependsOn("prepareIdeSources")
}
