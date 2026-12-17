import kotlinx.validation.KotlinApiBuildTask
import kotlinx.validation.KotlinApiCompareTask
import org.jetbrains.dokka.gradle.engine.parameters.KotlinPlatform
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
    id("org.jetbrains.dokka") // version set in the root build
}

description = "Android Bluetooth Classic (SPP) and Bluetooth LE transports for ELM327 adapters, for use with obd-core."

android {
    namespace = "io.github.al0new0lf.obd.android"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        minSdk = 23
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    explicitApi()
}

// Public API snapshot in api/, same format and task names as the other obd modules:
// `checkKotlinAbi` fails when the API changes, `updateKotlinAbi` accepts the change.
// Kotlin's built-in abiValidation() doesn't see AGP 9's built-in Kotlin compilation yet (its dump
// comes out empty), so this uses the standalone validator's tasks on the compiled release classes.
val apiFileName = "${project.name}.api"
val dumpKotlinAbi = tasks.register<KotlinApiBuildTask>("dumpKotlinAbi") {
    description = "Dumps the public API of the release classes into build/abi."
    inputClassesDirs.from(
        tasks.named<KotlinJvmCompile>("compileReleaseKotlin").flatMap { it.destinationDirectory }
    )
    outputApiFile.set(layout.buildDirectory.file("abi/$apiFileName"))
}
val checkKotlinAbi = tasks.register<KotlinApiCompareTask>("checkKotlinAbi") {
    group = "verification"
    description = "Checks that the public API matches api/$apiFileName."
    projectApiFile.set(layout.projectDirectory.file("api/$apiFileName"))
    generatedApiFile.set(dumpKotlinAbi.flatMap { it.outputApiFile })
}
tasks.register<Copy>("updateKotlinAbi") {
    group = "verification"
    description = "Writes the current public API to api/$apiFileName."
    from(dumpKotlinAbi.flatMap { it.outputApiFile })
    into(layout.projectDirectory.dir("api"))
}
tasks.named("check") { dependsOn(checkKotlinAbi) }

// Dokka doesn't see the sources of AGP 9's built-in Kotlin compilation yet: register them by hand,
// with android.jar and the release compile classpath so types and links resolve.
dokka {
    dokkaSourceSets.register("main") {
        displayName.set("android")
        analysisPlatform.set(KotlinPlatform.AndroidJVM)
        sourceRoots.from("src/main/kotlin")
        classpath.from(androidComponents.sdkComponents.bootClasspath)
        classpath.from(
            configurations.named("releaseCompileClasspath").map { config ->
                config.incoming.artifactView {
                    attributes { attribute(Attribute.of("artifactType", String::class.java), "jar") }
                    lenient(true)
                }.files
            },
        )
    }
}

dependencies {
    api(project(":obd-core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.annotation)

    testImplementation(libs.junit)
}

publishing {
    publications {
        register<MavenPublication>("release") {
            afterEvaluate { from(components["release"]) }
        }
    }
}
