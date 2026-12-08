plugins {
    id("manimals.bridge")
}

// Compiled against the same version the server needs.
val betterModel = "io.github.toxicity188:bettermodel-bukkit-api:3.8.0"

dependencies {
    compileOnly(betterModel)

    testImplementation(betterModel)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation("io.mockk:mockk:1.14.13")
}
