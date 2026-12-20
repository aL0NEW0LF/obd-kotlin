pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "car scanner"
include(":app")

// The open-source OBD library. Everything under obd/ is self-contained (it never depends on :app),
// so it can later be moved to its own repository with `git subtree split --prefix=obd`.
include(":obd-core", ":obd-android", ":obd-simulator", ":obd-signalsets")
project(":obd-core").projectDir = file("obd/core")
project(":obd-android").projectDir = file("obd/android")
project(":obd-simulator").projectDir = file("obd/simulator")
project(":obd-signalsets").projectDir = file("obd/signalsets")
