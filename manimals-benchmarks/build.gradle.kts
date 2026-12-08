plugins {
    id("manimals.kotlin")
    id("manimals.test")
}

dependencies {
    implementation(project(":manimals-engine"))
    implementation(project(":manimals-testkit"))
}
