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
        // The embedded J2V8 AAR declares Android API 26 as its minimum.
        minSdk = 26
        targetSdk = 36
        // The target handset uses ARM64; omit unused x86/32-bit V8 binaries.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        versionCode = generatedVersionCode
        versionName = generatedVersionName
    }

    buildTypes {
        release {
            // Keep the standalone ARM64 V8 engine, but shrink unused Java code
            // and resources before the APK is signed.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // Compress the embedded V8 shared library inside the APK. Android
        // extracts it at install time, so V8 remains bundled and runnable
        // while the APK download itself is much smaller.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*"
            )
        }
    }
}

// No WebView, AndroidX WebKit, browser view or external game engine.
dependencies {
    // Standalone V8 runtime (Chromium's JavaScript engine), not Android WebView.
    // Fork includes modern V8 and 16 KB page-aligned Android native libraries.
    implementation("io.github.k4k7us23:j2v8:1.1")
}
