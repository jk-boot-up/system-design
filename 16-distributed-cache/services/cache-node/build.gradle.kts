plugins {
    application
}

group = "com.jkbootup.cache"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

// The node is plain JDK: the store, the protocol and the cluster are what this system is about, so no framework hides them.
dependencies {
    implementation("com.jkbootup.cache:cache-client:0.1.0")

    testImplementation(platform(libs.junit.bom))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation(libs.assertj)
    testImplementation(libs.testcontainers)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    mainClass = "com.jkbootup.cache.node.NodeMain"
}

tasks.test {
    maxHeapSize = "512m"
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
}
