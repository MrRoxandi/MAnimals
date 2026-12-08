// Adapters and bridges: they see the API and Paper, never core or each other.
plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
}

dependencies {
    implementation(project(":manimals-api"))
}
