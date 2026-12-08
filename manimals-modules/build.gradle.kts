// Built-in modules are written like addons: API and pure engine helpers only, never core.
plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
}

dependencies {
    implementation(project(":manimals-api"))
    implementation(project(":manimals-engine"))
}
