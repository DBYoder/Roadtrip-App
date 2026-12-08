plugins {
    kotlin("jvm")
    application
}

group = "app.roadtrip"

dependencies {
    // JSON tree parsing only (no codegen plugin needed); works on Android too.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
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

application {
    mainClass.set("app.roadtrip.engine.sim.DemoKt")
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("failed", "skipped"); showStandardStreams = false }
}
