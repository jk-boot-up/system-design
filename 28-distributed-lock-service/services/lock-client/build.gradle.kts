plugins {
    java
    application
}

group = "com.jkbootup.locks"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

application {
    mainClass = "com.jkbootup.locks.cli.Main"
}

dependencies {
    implementation(libs.jackson.databind)
    implementation(libs.jedis)                      // only for the comparison with a Redis lock
    runtimeOnly(libs.postgresql)                    // the store that the lock protects
    runtimeOnly(libs.slf4j.nop)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
    maxHeapSize = "384m"
    testLogging { showStandardStreams = true; events("failed") }
}
