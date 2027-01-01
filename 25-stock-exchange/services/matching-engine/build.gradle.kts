plugins {
    java
    application
}

group = "com.jkbootup.exchange"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

application {
    mainClass = "com.jkbootup.exchange.EngineMain"
}

dependencies {
    // The only library in production: the driver for the witness row that decides which node leads. Everything else is the JDK.
    runtimeOnly(libs.postgresql)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj)
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly(libs.postgresql)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-Xlint:all,-serial,-this-escape")
}

tasks.test {
    maxHeapSize = "512m"
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// ./gradlew bench : the core alone, against a TreeMap book and against threads that share a lock.
tasks.register<JavaExec>("bench") {
    group = "verification"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.jkbootup.exchange.bench.CoreBenchmark"
    jvmArgs("-Xmx512m", "-XX:+UseSerialGC")
}
