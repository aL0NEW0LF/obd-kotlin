import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.vanniktech.maven.publish)
}

description = "Simulated ELM327 adapter and petrol engine ECU, to develop and test OBD apps without a car."

kotlin {
    explicitApi()

    @OptIn(ExperimentalAbiValidation::class)
    abiValidation { referenceDumpDir.set(layout.projectDirectory.dir("api")) }

    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":obd-core")) // exposes ObdTransport
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
