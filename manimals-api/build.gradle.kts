plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
    `maven-publish`
}

kotlin {
    explicitApi()
}

dependencies {
    // The events extend the event system of the server.
    testImplementation(libs.paper.api)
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
