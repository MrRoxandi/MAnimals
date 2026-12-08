import manimals.build.mirror

plugins {
    id("manimals.kotlin")
    id("manimals.test")
    // The fake model backend implements an interface of the API that takes entities.
    id("manimals.paper")
}

dependencies {
    implementation(project(":manimals-api"))
    implementation(project(":manimals-engine"))
}

// The fixtures are copies of docs/examples. A difference rewrites the copies and fails, so it gets committed.
val syncExamples =
    tasks.register("syncExamples") {
        group = "verification"
        description = "Copies docs/examples into the fixtures and fails if the copies differed."
        val examples =
            rootProject.layout.projectDirectory
                .dir("docs/examples")
                .asFile
        val fixtures = layout.projectDirectory.dir("src/main/resources/fixtures").asFile
        doLast {
            val differed = mirror(examples, fixtures)
            if (differed.isNotEmpty()) {
                throw GradleException("Fixtures differed from docs/examples and were updated, commit them: $differed")
            }
        }
    }

tasks.processResources {
    dependsOn(syncExamples)
}
