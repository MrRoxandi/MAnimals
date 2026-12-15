// The regions of WorldGuard: the flags `manimals-ride`, `manimals-fly`, `manimals-breed`, `manimals-wild-spawn` and
// `manimals-damage`, and the names of the regions an animal stands in (R-BRG-04). The API of the plugin is
// compile-only: nothing of it may end up in the jar, and the bridge is only added when the plugin is there.
plugins {
    id("manimals.bridge")
}

dependencies {
    // Not transitive: WorldGuard pins Guava, Gson and fastutil strictly, which conflicts with Paper's.
    compileOnly(libs.worldguard) { isTransitive = false }
    compileOnly(libs.worldguard.core) { isTransitive = false }
    compileOnly(libs.worldedit.core) { isTransitive = false }
    compileOnly(libs.worldedit.bukkit) { isTransitive = false }

    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.mockk)
}
