pluginManagement {
    repositories {
        // Google-hosted mirror of Maven Central: Central itself rate-limits (HTTP 429) shared CI/proxy IPs.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
        mavenCentral()
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
    }
    // Versions live here (not in the root build file) so the :engine-only build never has to resolve the Android plugin.
    // The root build file must NOT apply any plugin, or the Kotlin plugin loads in the root classloader and can't see AGP.
    plugins {
        id("org.jetbrains.kotlin.jvm") version "2.0.21"
        id("com.android.application") version "8.7.3"
        id("org.jetbrains.kotlin.android") version "2.0.21"
    }
}
dependencyResolutionManagement {
    repositories {
        // Google-hosted mirror of Maven Central: Central itself rate-limits (HTTP 429) shared CI/proxy IPs.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
    }
}
rootProject.name = "roadtrip-app"
include(":engine")
// PARKED: the Android app (HUD / Android Auto / routing) was written against the old route-based engine and no longer
// compiles. Its last working version is commit 0f780cf. The dashboard is moving into an Open Launcher widget instead.
// Build it anyway with -PwithApp=true.
if (providers.gradleProperty("withApp").orNull == "true") {
    include(":app")
}
