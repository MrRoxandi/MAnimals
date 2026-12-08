plugins {
    id("manimals.kotlin")
    id("manimals.test")
}

dependencies {
    implementation(project(":manimals-api"))
    implementation(project(":manimals-engine"))
}
