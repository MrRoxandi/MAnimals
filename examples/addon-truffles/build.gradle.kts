plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
}

dependencies {
    compileOnly(project(":manimals-api"))
    testImplementation(project(":manimals-api"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockk)
}

tasks.processResources {
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching(listOf("paper-plugin.yml", "plugin.yml")) { expand(props) }
}
