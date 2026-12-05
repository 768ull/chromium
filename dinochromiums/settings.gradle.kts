pluginManagement {
    repositories {
        google()
        // Google-hosted Maven Central mirror is a fallback for Maven Central
        // rate limits (HTTP 429) on shared GitHub-hosted runners.
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Resolve Maven Central artifacts via the mirror before repo.maven.apache.org.
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2")
        }
        mavenCentral()
    }
}

rootProject.name = "Dinochromiums"
include(":app")
