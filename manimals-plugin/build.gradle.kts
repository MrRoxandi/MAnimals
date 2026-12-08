plugins {
    alias(libs.plugins.shadow)
}

dependencies {
    compileOnly(libs.paper.api)
    implementation(project(":manimals-core"))
}

tasks.processResources {
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching("paper-plugin.yml") { expand(props) }
}

// On a case-insensitive file system the thin jar would otherwise overwrite the shaded one.
tasks.jar {
    archiveClassifier = "plain"
}

tasks.shadowJar {
    archiveFileName = "MAnimals-${project.version}.jar"
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}
