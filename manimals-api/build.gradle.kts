import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
    `maven-publish`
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

java {
    withSourcesJar()
}

publishing {
    publications {
        create<MavenPublication>("api") {
            from(components["java"])
            pom {
                licenses {
                    license {
                        name = "LGPL-3.0-or-later"
                        url = "https://www.gnu.org/licenses/lgpl-3.0.html"
                    }
                }
            }
        }
    }
    repositories {
        maven("https://maven.pkg.github.com/MrRoxandi/MAnimals") {
            name = "GitHubPackages"
            credentials {
                username = providers.environmentVariable("GITHUB_ACTOR").orNull
                password = providers.environmentVariable("GITHUB_TOKEN").orNull
            }
        }
    }
}
