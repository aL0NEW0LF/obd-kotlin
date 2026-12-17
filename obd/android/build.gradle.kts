plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

description = "Android Bluetooth (SPP) transport for ELM327 adapters, for use with obd-core."

android {
    namespace = "io.github.aL0NEW0LF.obd.android"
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

dependencies {
    api(project(":obd-core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.annotation)
}

publishing {
    publications {
        register<MavenPublication>("release") {
            afterEvaluate { from(components["release"]) }
        }
    }
}
