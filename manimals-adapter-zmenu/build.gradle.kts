// The animal card on zMenu (P2-08). The API of the plugin is compile-only: nothing of it may end up in the jar, and
// the adapter is only useful while zMenu is there.
plugins {
    id("manimals.bridge")
}

dependencies {
    compileOnly(libs.zmenu.api)

    testImplementation(libs.zmenu.api)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.mockk)
}
