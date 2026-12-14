plugins {
    id("manimals.kotlin")
    id("manimals.test")
    alias(libs.plugins.jmh)
}

dependencies {
    implementation(project(":manimals-engine"))
    implementation(project(":manimals-testkit"))
    implementation(libs.quill.expr)
}

jmh {
    warmupIterations.set(3)
    iterations.set(3)
    fork.set(1)
}
