plugins {
    kotlin("jvm")
}

group = "app.roadtrip"

dependencies {
    testImplementation(kotlin("test"))
}

// Emit Java 17 bytecode (matches the Android modules) on whatever JDK >= 17 is installed.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}


tasks.test {
    useJUnitPlatform()
    testLogging { events("failed", "skipped"); showStandardStreams = false }
}
