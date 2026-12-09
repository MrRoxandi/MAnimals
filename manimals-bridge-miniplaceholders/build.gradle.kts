plugins {
    id("manimals.bridge")
}

dependencies {
    compileOnly(libs.miniplaceholders.api)

    testImplementation(libs.miniplaceholders.api)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
}
