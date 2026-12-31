plugins { application }

repositories { mavenCentral() }

java { toolchain.languageVersion.set(JavaLanguageVersion.of(17)) }
application { mainClass.set("com.cozooo.dlc_manager.index.UpdateIndex") }

dependencies {
    implementation("com.cozooo:dclanguage:0.2.1")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8" }
tasks.processResources {
    from("../../src/main/resources") {
        include("META-INF/dlc-manager/dlc-definition.json")
    }
}
tasks.test { useJUnitPlatform() }
