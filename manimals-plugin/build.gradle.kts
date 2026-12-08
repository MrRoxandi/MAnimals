plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
    alias(libs.plugins.shadow)
    alias(libs.plugins.run.paper)
}

dependencies {
    implementation(project(":manimals-core"))
    implementation(project(":manimals-modules"))
    implementation(project(":manimals-adapter-bettermodel"))
    implementation(project(":manimals-adapter-zmenu"))

    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
}

tasks.processResources {
    val props =
        mapOf(
            "version" to project.version.toString(),
            "kotlin" to libs.versions.kotlin.get(),
        )
    inputs.properties(props)
    filesMatching(listOf("paper-plugin.yml", "manimals-libraries.txt")) { expand(props) }
}

// On a case-insensitive file system the thin jar would otherwise overwrite the shaded one.
tasks.jar {
    archiveClassifier = "plain"
}

tasks.shadowJar {
    archiveFileName = "MAnimals-${project.version}.jar"

    // Provided at runtime by MAnimalsLoader.
    dependencies {
        exclude(dependency("org.jetbrains.kotlin:.*:.*"))
        exclude(dependency("org.jetbrains:annotations:.*"))
    }

    val libs = "dev.roxandi.manimals.libs"
    relocate("org.snakeyaml.engine", "$libs.snakeyaml")
    relocate("org.apache.commons.jexl3", "$libs.jexl")
    relocate("org.apache.commons.logging", "$libs.logging")
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}

tasks.runServer {
    minecraftVersion("1.21.11")
    runDirectory = rootProject.layout.projectDirectory.dir("run")
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
}
