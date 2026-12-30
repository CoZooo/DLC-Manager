pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
    val versions = java.util.Properties().apply {
        file("../../gradle.properties").inputStream().use(::load)
    }
    plugins {
        kotlin("jvm") version versions.getProperty("kotlin_version")
        kotlin("plugin.serialization") version versions.getProperty("kotlin_version")
        id("org.jetbrains.kotlin.plugin.compose") version versions.getProperty("kotlin_version")
        id("org.jetbrains.compose") version "1.13.0"
        id("dev.nucleusframework") version "3.0.9"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "dlc-desktop-manager"
