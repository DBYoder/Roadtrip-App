plugins {
    `java-library`
}

// BRouter's runtime modules (util, codec, expressions, mapaccess, core) merged into one
// dependency-free Java module. Vendored unchanged: see README.md.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:none")
}
