// Pure Kotlin: no Bukkit, Paper or Adventure dependencies here.
plugins {
    id("manimals.kotlin")
    id("manimals.test")
}

dependencies {
    implementation(libs.snakeyaml.engine)
    testImplementation(project(":manimals-testkit"))
}
