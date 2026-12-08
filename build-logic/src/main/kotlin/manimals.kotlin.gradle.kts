plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jlleitschuh.gradle.ktlint")
    id("dev.detekt")
}

val libs = the<VersionCatalogsExtension>().named("libs")

kotlin {
    // BetterModel 3.x is built for Java 25.
    jvmToolchain(25)
    compilerOptions {
        allWarningsAsErrors = true
    }
}

ktlint {
    version = libs.findVersion("ktlintEngine").get().requiredVersion
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt.yml"))
}

tasks.withType<Jar>().configureEach {
    from(rootProject.files("LICENSE", "LICENSE.GPL")) { into("META-INF") }
    manifest {
        attributes(
            "Implementation-Title" to project.name,
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to "Roxandi",
        )
    }
}
