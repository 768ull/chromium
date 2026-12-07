plugins {
    id("com.android.application")
}

val ciBuildNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull
    ?.toIntOrNull()
val generatedVersionCode = ciBuildNumber ?: 1
val generatedVersionName = ciBuildNumber?.let { "1.$it" } ?: "1.0"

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

dependencies {
    implementation("androidx.webkit:webkit:1.18.0")
}
