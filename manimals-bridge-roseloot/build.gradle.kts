// The loot tables of RoseLoot, which a species names with `death_loot: roseloot:<table>` (R-BRG-06). The API of the
// plugin is compile-only: nothing of it may end up in the jar, and the bridge is only added when the plugin is there.
plugins {
    id("manimals.bridge")
}

dependencies {
    compileOnly(libs.roseloot)

    testImplementation(libs.roseloot)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.mockk)
}
