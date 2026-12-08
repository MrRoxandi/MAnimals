plugins {
    id("manimals.bridge")
}

dependencies {
    compileOnly(libs.bettermodel.api)

    testImplementation(libs.bettermodel.api)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.mockk)
}
