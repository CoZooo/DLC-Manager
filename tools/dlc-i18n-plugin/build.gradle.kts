plugins {
    java
}

group = "com.cozooo.dlc_manager"

val intellijHome = providers.gradleProperty("intellijHome")
    .orElse("/Applications/IntelliJ IDEA.app/Contents")
val easyI18nHome = providers.gradleProperty("easyI18nHome")
    .orElse(providers.systemProperty("user.home").map {
        "$it/Library/Application Support/JetBrains/IntelliJIdea2026.3/plugins/easy-i18n"
    })

java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))

dependencies {
    compileOnly(fileTree("${intellijHome.get()}/lib") { include("*.jar") })
    compileOnly(fileTree("${intellijHome.get()}/plugins/properties/lib") { include("*.jar") })
    compileOnly(fileTree("${easyI18nHome.get()}/lib") { include("easy-i18n-*.jar") })
}

tasks.compileJava {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-proc:none")
}

val buildPlugin = tasks.register<Zip>("buildPlugin") {
    archiveFileName.set("${project.name}.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    into("${project.name}/lib") { from(tasks.jar) }
}

tasks.assemble { dependsOn(buildPlugin) }
