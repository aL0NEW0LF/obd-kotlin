plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release APKs are built by .github/workflows/app-release.yml from a tag app-vX.Y.Z that must match
// APP_VERSION in gradle.properties.
val appVersion = providers.gradleProperty("APP_VERSION").get()

// The app is built with the library in this repository (obd/), so this is the version it ships with.
val obdVersion = providers.gradleProperty("OBD_VERSION").get()

// Android only installs an update whose versionCode is higher, so derive it from the version instead
// of keeping a second number in step by hand: 1.2.3 -> 1_002_003.
fun versionCodeOf(version: String): Int {
    val match = Regex("""(\d+)\.(\d{1,3})\.(\d{1,3})""").matchEntire(version)
        ?: error("APP_VERSION must look like 1.2.3, not $version")
    val (major, minor, patch) = match.destructured
    return major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt()
}

android {
    namespace = "io.github.al0new0lf.carscanner"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "io.github.al0new0lf.carscanner"
        // Android 12, the first version with the Bluetooth permissions the app asks for.
        minSdk = 31
        targetSdk = 37
        versionCode = versionCodeOf(appVersion)
        versionName = appVersion
        buildConfigField("String", "OBD_VERSION", "\"$obdVersion\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The release key comes from Gradle properties (app-release.yml passes them from secrets), so it
    // never sits in the repository. Without them the release APK is built unsigned.
    val releaseStoreFile = providers.gradleProperty("appSigningStoreFile")
    if (releaseStoreFile.isPresent) {
        signingConfigs.create("release") {
            storeFile = file(releaseStoreFile.get())
            storePassword = providers.gradleProperty("appSigningStorePassword").get()
            keyAlias = providers.gradleProperty("appSigningKeyAlias").get()
            keyPassword = providers.gradleProperty("appSigningKeyPassword").get()
        }
    }

    // Lists the translations (values-fr, values-ar…) for Android's per-app language setting; the
    // default language is in res/resources.properties.
    androidResources {
        generateLocaleConfig = true
    }

    buildTypes {
        // Pseudo-locales en-XA (long text) and ar-XB (right to left) to check layouts without a translator.
        debug {
            isPseudoLocalesEnabled = true
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            // The whole app, not only some packages (packageScope): that mode is experimental, and it
            // produced a 0.1.0 that crashed at launch.
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true // the versions on the Settings screen
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.reorderable) // drag to reorder the dashboard tiles
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Coroutines + our OBD library (obd/)
    implementation(libs.kotlinx.coroutines.android)
    implementation(project(":obd-core"))
    implementation(project(":obd-android"))
    implementation(project(":obd-simulator"))
    implementation(project(":obd-signalsets"))
    implementation(libs.kotlinx.serialization.json) // GitHub's list of OBDb repositories

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
