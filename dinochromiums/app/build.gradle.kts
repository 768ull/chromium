plugins {
    id("com.android.application")
}

val nativeBuildNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull
    ?.toIntOrNull() ?: 1
// Keep the native V1 installable over the previously published WebView APK.
// The existing releases used versionCode values below 1000.
val generatedVersionCode = 1000 + nativeBuildNumber
val generatedVersionName = "2.0-native-" + nativeBuildNumber

android {
    namespace = "com.dinochromiums.game"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dinochromiums.game"
        minSdk = 24
        targetSdk = 36
        versionCode = generatedVersionCode
        versionName = generatedVersionName
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*"
            )
        }
    }
}

// No WebView, AndroidX WebKit, browser engine or external game engine dependency.
dependencies {
    // Standalone V8 runtime (Chromium's JavaScript engine), not Android WebView.
    // Fork includes modern V8 and 16 KB page-aligned Android native libraries.
    implementation("io.github.k4k7us23:j2v8:1.1")
}
