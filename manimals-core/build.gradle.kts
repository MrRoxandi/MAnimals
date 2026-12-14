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
    implementation(libs.mccoroutine.bukkit.api)
    runtimeOnly(libs.mccoroutine.bukkit.core)
    implementation(libs.coroutines.core)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.mockk)
}
