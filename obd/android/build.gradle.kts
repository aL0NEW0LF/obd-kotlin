plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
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
