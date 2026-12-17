import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.vanniktech.maven.publish)
}

description = "ELM327 / OBD-II client: cancellation-safe command queue, multi-ECU reply parsing, " +
    "live PIDs, fault codes, freeze frame and readiness monitors."

kotlin {
    explicitApi()

    // Public API snapshot in api/: `checkKotlinAbi` fails when the API changes without an update.
    @OptIn(ExperimentalAbiValidation::class)
    abiValidation { referenceDumpDir.set(layout.projectDirectory.dir("api")) }

    // Only the JVM target for now (Android, desktop). The code in commonMain uses no java.* APIs,
    // so iOS / native targets can be added without changing it.
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
