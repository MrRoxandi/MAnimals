plugins {
    id("manimals.bridge")
}

dependencies {
    compileOnly(libs.placeholderapi)

    testImplementation(libs.placeholderapi)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
}
