// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
}

// Shared Maven coordinates and POM metadata for the OBD library modules (obd/*).
// Coordinates come from gradle.properties (OBD_GROUP, OBD_VERSION).
subprojects {
    if (!name.startsWith("obd-")) return@subprojects
    group = providers.gradleProperty("OBD_GROUP").get()
    version = providers.gradleProperty("OBD_VERSION").get()

    pluginManager.withPlugin("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(project.name)
                    description.set(project.description)
                    licenses {
                        license {
                            name.set("The Apache License, Version 2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        }
                    }
                }
            }
        }
    }
}
