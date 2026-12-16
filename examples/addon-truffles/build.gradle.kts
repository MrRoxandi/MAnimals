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
