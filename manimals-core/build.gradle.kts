plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
}

dependencies {
    implementation(project(":manimals-api"))
    implementation(project(":manimals-engine"))
    implementation(libs.cloud.core)
    implementation(libs.cloud.paper)
    implementation(libs.mccoroutine.bukkit.api)
    runtimeOnly(libs.mccoroutine.bukkit.core)
    implementation(libs.coroutines.core)
    // Downloaded by MAnimalsLoader at runtime, like the JDBC drivers; the jar does not shade them.
    compileOnly(libs.hikari)
    compileOnly(libs.exposed.jdbc)
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.mockk)
    testImplementation(libs.hikari)
    testImplementation(libs.exposed.jdbc)
    testImplementation(libs.postgresql.jdbc)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.mariadb.jdbc)
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.testcontainers.mariadb)
    testImplementation(libs.testcontainers.postgresql)
}
