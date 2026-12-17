import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
    id("com.vanniktech.maven.publish") version "0.37.0"
}

group = "io.github.mrroxandi"
version = "1.0.0"

tasks.withType<org.gradle.api.tasks.bundling.AbstractArchiveTask>().configureEach {
    if (name == "plainJavadocJar") {
        from(rootProject.file("docs/api/README.md"))
        from("api/manimals-api.api")
    }
}

kotlin {
    explicitApi()

    @OptIn(ExperimentalAbiValidation::class)
    abiValidation()
}

tasks.register("apiDump") {
    group = "verification"
    description = "Update the reference ABI for review."
    dependsOn("updateKotlinAbi")
}

val apiCheck =
    tasks.register("apiCheck") {
        group = "verification"
        description = "Compare the compiled API with the committed ABI."
        dependsOn("checkKotlinAbi")
    }

tasks.check {
    dependsOn(apiCheck)
}

dependencies {
    // The events extend the event system of the server.
    testImplementation(libs.paper.api)
    // A block of a value class is not made without a server; a mock is enough for the data.
    testImplementation(libs.mockk)
}

mavenPublishing {
    if (providers.gradleProperty("centralRelease").isPresent) {
        require(providers.environmentVariable("GITHUB_REF_NAME").get() == "api-v${project.version}")
        publishToMavenCentral(automaticRelease = true)
        signAllPublications()
    }

    pom {
        name = "MAnimals API"
        description = "Public API for MAnimals add-ons on Paper."
        url = "https://github.com/MrRoxandi/MAnimals"
        licenses {
            license {
                name = "LGPL-3.0-or-later"
                url = "https://www.gnu.org/licenses/lgpl-3.0.html"
            }
        }
        developers {
            developer {
                id = "MrRoxandi"
                name = "Roxandi"
                url = "https://github.com/MrRoxandi"
            }
        }
        scm {
            url = "https://github.com/MrRoxandi/MAnimals"
            connection = "scm:git:https://github.com/MrRoxandi/MAnimals.git"
            developerConnection = "scm:git:ssh://git@github.com/MrRoxandi/MAnimals.git"
            tag = "api-v${project.version}"
        }
    }
}
