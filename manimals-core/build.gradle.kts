plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
}

dependencies {
    implementation(project(":manimals-api"))
    implementation(project(":manimals-engine"))
    implementation(libs.cloud.core)
    implementation(libs.cloud.paper)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.mockk)
}
