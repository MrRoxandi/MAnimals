// The skeleton of a bridge (ARCHITECTURE.md §9): copy this folder, rename it, and replace the sample provider.
// It has no dependency of its own: a real bridge adds `compileOnly` on the API of its plugin.
plugins {
    id("manimals.bridge")
}

dependencies {
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
}
