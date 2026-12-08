plugins {
    id("manimals.coverage")
    alias(libs.plugins.shadow) apply false
    alias(libs.plugins.run.paper) apply false
}

allprojects {
    group = "dev.roxandi.manimals"
    version = providers.gradleProperty("manimalsVersion").get()
}
