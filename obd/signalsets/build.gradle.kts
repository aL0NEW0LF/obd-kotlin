import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.vanniktech.maven.publish)
}

description = "Reads manufacturer-specific values described by OBDb signal sets, through obd-core."

kotlin {
    explicitApi()

    @OptIn(ExperimentalAbiValidation::class)
    abiValidation { referenceDumpDir.set(layout.projectDirectory.dir("api")) }

    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":obd-core")) // exposes ObdClient
            // Only the JSON tree API: no serialization compiler plugin needed.
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest.dependencies {
            implementation(project(":obd-simulator"))
        }
    }
}
