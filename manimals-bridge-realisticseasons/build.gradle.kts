// RealisticSeasons: the season and the temperature of a world (R-BRG-02). The plugin publishes no Maven artifact, so
// its few calls are made reflectively through `ReflectiveSeasons`; nothing of it is compiled against or packed.
plugins {
    id("manimals.bridge")
}

dependencies {
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockk)
}
