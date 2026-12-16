rootProject.name = "MAnimals"

pluginManagement {
    includeBuild("build-logic")
}

include(
    "addon-truffles",
    "manimals-api",
    "manimals-engine",
    "manimals-core",
    "manimals-modules",
    "manimals-adapter-bettermodel",
    "manimals-adapter-inventory",
    "manimals-bridge-craftengine",
    "manimals-bridge-customcrops",
    "manimals-bridge-template",
    "manimals-bridge-roseloot",
    "manimals-bridge-worldguard",
    "manimals-bridge-marriagemaster",
    "manimals-plugin",
    "manimals-bridge-placeholderapi",
    "manimals-bridge-miniplaceholders",
    "manimals-bridge-realisticseasons",
    "manimals-testkit",
    "manimals-architecture-tests",
    "manimals-benchmarks",
)

project(":addon-truffles").projectDir = file("examples/addon-truffles")

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeGroup("com.github.MrRoxandi.Quill") }
        }
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://repo.extendedclip.com/releases/") {
            content { includeGroup("me.clip") }
        }
        maven("https://repo.codemc.io/repository/maven-releases/") {
            content { includeGroup("com.github.retrooper") }
        }
        // The API of the bridges is compile-only and comes from the plugin author.
        maven("https://repo.momirealms.net/releases/") {
            content { includeGroup("net.momirealms") }
        }
        maven("https://repo.rosewooddev.io/repository/public/") {
            content { includeGroup("dev.rosewood") }
        }
        maven("https://maven.enginehub.org/repo/") {
            content {
                includeGroupByRegex("com\\.sk89q.*")
                includeGroupByRegex("org\\.enginehub.*")
            }
        }
        maven("https://repo.tcoded.com/releases") {
            content { includeGroup("com.tcoded") }
        }
    }
}
