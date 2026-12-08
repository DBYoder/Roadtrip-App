plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.roadtrip.grid"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.roadtrip.grid"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.2.0"
    }

    buildTypes {
        // Debug-signed builds install fine for sideloading; Android Auto only needs "Unknown sources" on.
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    testOptions {
        unitTests { isIncludeAndroidResources = true }
    }
}

// Renders the HUD at several screen shapes to PNGs (Robolectric native graphics) so layouts can be reviewed without a device.
tasks.withType<Test>().configureEach {
    systemProperty("previews.dir", layout.buildDirectory.dir("previews").get().asFile.absolutePath)
    // Robolectric fetches its android-all jars from Maven Central, which rate-limits CI: use Google's mirror.
    systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/")
    systemProperty("robolectric.dependency.repo.id", "central-mirror")
}

dependencies {
    implementation(project(":engine"))
    implementation(project(":offline"))
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.car.app:app-projected:1.4.0")
    implementation("androidx.lifecycle:lifecycle-common:2.8.7")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
