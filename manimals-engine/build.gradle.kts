// Pure Kotlin: no Bukkit, Paper or Adventure dependencies here.
plugins {
    id("manimals.kotlin")
    id("manimals.test")
}

dependencies {
    implementation(libs.snakeyaml.engine)
    implementation(libs.commons.jexl3)
    testImplementation(project(":manimals-testkit"))
    // The sandbox tests also attack JEXL directly.
    testImplementation(libs.commons.jexl3)
}

// A test compares the diagnostic codes with this file, so a change to it must run the tests again.
tasks.test {
    inputs.files(rootProject.file("docs/DSL.md"))
}
