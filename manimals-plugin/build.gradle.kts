plugins {
    id("manimals.kotlin")
    id("manimals.test")
    id("manimals.paper")
    alias(libs.plugins.shadow)
    alias(libs.plugins.run.paper)
}

dependencies {
    implementation(project(":manimals-api"))
    implementation(project(":manimals-core"))
    implementation(project(":manimals-modules"))
    implementation(project(":manimals-adapter-bettermodel"))
    implementation(project(":manimals-adapter-inventory"))
    implementation(project(":manimals-bridge-craftengine"))
    implementation(project(":manimals-bridge-customcrops"))
    implementation(project(":manimals-bridge-roseloot"))
    implementation(project(":manimals-bridge-worldguard"))
    implementation(project(":manimals-bridge-marriagemaster"))
    implementation(project(":manimals-bridge-placeholderapi"))
    implementation(project(":manimals-bridge-miniplaceholders"))
    implementation(project(":manimals-bridge-realisticseasons"))

    testImplementation(project(":manimals-engine"))
    testImplementation(project(":manimals-testkit"))
    testImplementation(libs.paper.api)
    testImplementation(libs.mockbukkit)
    // The plugin classes open the database through the runtime libraries.
    testImplementation(libs.hikari)
    testImplementation(libs.exposed.jdbc)
    testImplementation(libs.postgresql.jdbc)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.mariadb.jdbc)
    // The bridges talk to the optional plugins; the test that compares them needs those APIs.
    testImplementation(libs.placeholderapi)
    testImplementation(libs.miniplaceholders.api)
}

// The built-in content, compiled by the test that loads it; `./gradlew :manimals-plugin:validateContent` runs only that.
tasks.register<Test>("validateContent") {
    group = "verification"
    description = "Compiles the built-in species, templates and behaviors; any diagnostic fails it."
    val test = sourceSets["test"]
    testClassesDirs = test.output.classesDirs
    classpath = test.runtimeClasspath
    useJUnitPlatform { includeTags("validateContent") }
}

tasks.test {
    useJUnitPlatform { excludeTags("workload") }
}

// Coverage verification must not run timing gates or instrument a benchmark fork.
kover.currentProject.instrumentation {
    disabledForTestTasks.add("loadTest")
}

// Each runtime gets a fresh mock scheduler and async dispatcher.
tasks.register<Test>("loadTest") {
    group = "verification"
    description = "Measures MockBukkit farm, companion, population and movement workloads."
    systemProperty("manimals.largeFarm", "true")
    systemProperty("manimals.soakMinutes", providers.gradleProperty("soakMinutes").getOrElse("0"))
    forkEvery = 1
    maxParallelForks = 1
    include("**/*LoadTest.class")
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("timings require a fresh run") { true }
    testLogging.showStandardStreams = true
    val test = sourceSets["test"]
    testClassesDirs = test.output.classesDirs
    classpath = test.runtimeClasspath
    useJUnitPlatform { includeTags("loadTest", "workload") }
}

tasks.processResources {
    val props =
        mapOf(
            "version" to project.version.toString(),
            "kotlin" to libs.versions.kotlin.get(),
            "hikari" to libs.versions.hikari.get(),
            "exposed" to libs.versions.exposed.get(),
            "postgresql" to libs.versions.postgresql.get(),
            "sqlite" to libs.versions.sqlite.get(),
            "mariadb" to libs.versions.mariadb.get(),
        )
    inputs.properties(props)
    filesMatching(listOf("paper-plugin.yml", "manimals-libraries.txt")) { expand(props) }
}

// On a case-insensitive file system the thin jar would otherwise overwrite the shaded one.
tasks.jar {
    archiveClassifier = "plain"
}

tasks.shadowJar {
    archiveFileName = "MAnimals-${project.version}.jar"

    // Provided at runtime by MAnimalsLoader.
    dependencies {
        exclude(dependency("org.jetbrains.kotlin:.*:.*"))
        exclude(dependency("org.jetbrains:annotations:.*"))
    }

    val libs = "dev.roxandi.manimals.libs"
    relocate("dev.roxandi.quill", "$libs.quill")
    relocate("org.snakeyaml.engine", "$libs.snakeyaml")
    relocate("org.apache.commons.jexl3", "$libs.jexl")
    relocate("org.apache.commons.logging", "$libs.logging")
    relocate("org.incendo.cloud", "$libs.cloud")
    relocate("io.leangen.geantyref", "$libs.geantyref")
    relocate("me.devnatan.inventoryframework", "$libs.inventoryframework")
    relocate("com.tcoded.folialib", "$libs.folialib")
    // MCCoroutine and kotlinx-coroutines stay under their own names: MCCoroutine reaches the server's own
    // scheduler by name, and a relocated coroutine runtime is not proven to keep its internal lookups working.
    transform<com.github.jengelman.gradle.plugins.shadow.transformers.ServiceFileTransformer>()

    // JEXL would offer itself as a javax.script engine of the whole server, under a class name that is gone.
    exclude("META-INF/services/javax.script.ScriptEngineFactory")
    // Module descriptors of the libraries, which describe packages that are gone.
    exclude("META-INF/versions/*/module-info.class")
}

// Keep the opt-in descriptor out of build/libs and the release workflow.
tasks.register<Zip>("foliaSmokeJar") {
    group = "verification"
    description = "Build an experimental jar for isolated Folia smoke tests."
    val pluginJar = tasks.shadowJar.flatMap { it.archiveFile }
    dependsOn(tasks.shadowJar)
    archiveFileName = "MAnimals-folia-smoke.jar"
    destinationDirectory = layout.buildDirectory.dir("smoke")
    from(zipTree(pluginJar)) {
        filesMatching("paper-plugin.yml") {
            filter { line -> if (line.startsWith("name:")) "$line\nfolia-supported: true" else line }
        }
    }
}

// The runtime sees a single content/ tree. Keep relocated classes off the test classpath.
val packagedContent by tasks.registering(Sync::class) {
    val jar = tasks.shadowJar.flatMap { it.archiveFile }
    from(zipTree(jar)) { include("content/**") }
    into(layout.buildDirectory.dir("packagedContent"))
}

tasks.withType<Test>().configureEach {
    classpath = files(packagedContent) + classpath
    val jar = tasks.shadowJar.flatMap { it.archiveFile }
    inputs.file(jar)
    doFirst { systemProperty("plugin.jar", jar.get().asFile.absolutePath) }
}

// ShadedJarTest runs the relocated libraries from the built jar.
tasks.test {
    val addon = project(":addon-truffles").tasks.named<Jar>("jar").flatMap { it.archiveFile }
    inputs.file(addon)
    doFirst { systemProperty("addon.jar", addon.get().asFile.absolutePath) }
    inputs.dir(rootProject.layout.projectDirectory.dir("docs/configuration/profiles"))
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}

tasks.runServer {
    minecraftVersion("1.21.11")
    runDirectory = rootProject.layout.projectDirectory.dir("run")
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
}
