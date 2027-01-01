plugins {
    java
    application
}

group = "com.jkbootup.metrics"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

application {
    mainClass = "com.jkbootup.metrics.shop.Main"
}

dependencies {
    // no dependencies on purpose: the exposition format is simple enough to write by hand

    testImplementation(platform(libs.junit.bom))
    testImplementation("org.junit.jupiter:junit-jupiter")

    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:all,-serial,-this-escape,-try")
}

tasks.test {
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
    maxHeapSize = "512m"
    // A test that waits for another process must fail with its name, not hang.
    systemProperty("junit.jupiter.execution.timeout.default", "4 m")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "SEPARATE_THREAD")
    testLogging { showStandardStreams = project.hasProperty("withContainers") }
}
