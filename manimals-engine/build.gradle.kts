// Pure Kotlin: no Bukkit, Paper or Adventure dependencies here.
plugins {
    id("manimals.kotlin")
    id("manimals.test")
}

dependencies {
    api(libs.quill.core)
    implementation(libs.quill.expr)
    implementation(libs.quill.actions)
    testImplementation(libs.quill.testkit)
    testImplementation(project(":manimals-testkit"))
}

// A test compares the diagnostic codes with this file, so a change to it must run the tests again.
tasks.test {
    inputs.files(rootProject.file("docs/DSL.md"))
}
