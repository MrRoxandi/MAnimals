// Pure Kotlin: no Bukkit, Paper or Adventure dependencies here.
plugins {
    id("manimals.kotlin")
    id("manimals.test")
}

dependencies {
    testImplementation(project(":manimals-testkit"))
}
