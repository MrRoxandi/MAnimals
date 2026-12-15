plugins {
    id("manimals.bridge")
}

dependencies {
    implementation(project(":manimals-engine"))
    implementation(libs.inventory.framework.paper)
    implementation(libs.inventory.framework.bukkit)

    testImplementation(project(":manimals-core"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    testRuntimeOnly(libs.hikari)
    testRuntimeOnly(libs.exposed.jdbc)
    testRuntimeOnly(libs.sqlite.jdbc)
}
