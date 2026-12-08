pluginManagement {
    repositories {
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
    plugins {
        id("com.android.application") version "8.7.3"
        id("org.jetbrains.kotlin.android") version "2.0.21"
    }
}
dependencyResolutionManagement {
    repositories {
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
// The Android app needs Google's Maven + SDK. Machines that can't reach them (e.g. a locked-down sandbox) can build and
// test :engine alone with -PnoAndroid=true.
if (providers.gradleProperty("noAndroid").orNull != "true") {
    include(":app")
}
