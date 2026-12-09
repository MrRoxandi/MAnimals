// CraftEngine items, blocks and furniture. The API is compile-only: the plugin is required at runtime only when
// the bridge is active, so nothing of it may end up in the jar (P2-02).
plugins {
    id("manimals.bridge")
}

dependencies {
    compileOnly(libs.craftengine.core)
    compileOnly(libs.craftengine.bukkit)

    testImplementation(libs.craftengine.core)
    testImplementation(libs.craftengine.bukkit)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.mockk)
}
