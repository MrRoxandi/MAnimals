plugins {
    id("manimals.kotlin")
    id("manimals.test")
}

dependencies {
    testImplementation(libs.konsist)
}

// The rules read the sources of other modules; without this a violation would not re-run the cached test.
tasks.test {
    inputs
        .files(
            rootProject.fileTree(rootDir) {
                include("manimals-*/src/**/*.kt", "manimals-*/src/**/*.java")
            },
        ).withPathSensitivity(PathSensitivity.RELATIVE)
}
