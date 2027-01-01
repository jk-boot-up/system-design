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
    mainClass = "com.jkbootup.locks.node.NodeMain"
}

dependencies {
    implementation(libs.jackson.databind)          // the only runtime dependency: JSON at the edge

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.testcontainers)
    testRuntimeOnly(libs.junit.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}

tasks.test {
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
    dependsOn(tasks.installDist)                    // the container test runs exactly these jars
    systemProperty("node.lib", layout.buildDirectory.dir("install/lock-node/lib").get().asFile.path)
    maxHeapSize = "384m"
    // -Dseeds=2000 runs a longer search through random histories
    systemProperty("seeds", System.getProperty("seeds", "150"))
    testLogging { showStandardStreams = true; events("failed") }
}
