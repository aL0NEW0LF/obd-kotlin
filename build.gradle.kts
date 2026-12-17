// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    // Only its task classes are used, by obd-android (see there).
    alias(libs.plugins.kotlinx.binary.compatibility.validator) apply false
    // Applied here too: `./gradlew :dokkaGenerate` builds one API site for all obd-* modules,
    // in build/dokka/html.
    alias(libs.plugins.dokka)
}

dependencies {
    dokka(project(":obd-core"))
    dokka(project(":obd-android"))
    dokka(project(":obd-simulator"))
}

dokka {
    moduleName.set("OBD library")
}

// Shared Maven coordinates, POM metadata and docs for the OBD library modules (obd/*).
// Coordinates come from gradle.properties (OBD_GROUP, OBD_VERSION).
subprojects {
    if (!name.startsWith("obd-")) return@subprojects
    group = providers.gradleProperty("OBD_GROUP").get()
    version = providers.gradleProperty("OBD_VERSION").get()

    pluginManager.apply("org.jetbrains.dokka")
    extensions.configure<org.jetbrains.dokka.gradle.DokkaExtension> {
        // Module.md holds the module description shown on the docs front page.
        dokkaSourceSets.configureEach {
            val moduleDoc = project.file("Module.md")
            if (moduleDoc.exists()) includes.from(moduleDoc)
        }
    }

    pluginManager.withPlugin("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                // Maven Central wants a -javadoc.jar next to each artifact: package the Dokka
                // HTML. One jar task per publication, so signing later doesn't trip over a file
                // shared between publications.
                val publicationName = name
                val javadocJar = tasks.register<Jar>("${publicationName}JavadocJar") {
                    description = "Dokka HTML docs packaged as the -javadoc.jar of the $publicationName publication."
                    group = "documentation"
                    archiveClassifier.set("javadoc")
                    destinationDirectory.set(layout.buildDirectory.dir("javadoc/$publicationName"))
                    from(tasks.named("dokkaGeneratePublicationHtml"))
                }
                artifact(javadocJar)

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
