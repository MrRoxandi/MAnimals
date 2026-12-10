// The plantings of CustomCrops, which `@crop`, `eat_crop`, `fertilize` and `till` reach (R-BRG-05). The API of the
// plugin is compile-only: nothing of it may end up in the jar, and the bridge is only added when the plugin is there.
plugins {
    id("manimals.bridge")
}

dependencies {
    compileOnly(libs.customcrops)

    testImplementation(libs.customcrops)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.mockk)
}
