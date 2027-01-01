import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    alias(libs.plugins.spring.boot)
}

group = "com.jkbootup.search"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

dependencies {
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("com.github.ben-manes.caffeine:caffeine")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    testImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    // The yardstick: Lucene is only ever on the test class path. The service does not use it.
    testImplementation(libs.lucene.core)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
    maxHeapSize = "512m"
    testLogging { events("failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// ./gradlew bench            indexing speed, size, query latency with and without pruning, Lucene beside it
// ./gradlew bench -Ppages=20000
tasks.register<JavaExec>("bench") {
    group = "verification"
    description = "Measures the hand-written index next to Lucene on the generated pages."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.jkbootup.search.bench.IndexBench"
    maxHeapSize = "900m"
    args(project.findProperty("pages") ?: "50000")
}

// ./gradlew values           prints the values shown in the animation and the documents
tasks.register<JavaExec>("values") {
    group = "verification"
    description = "Prints the values that the animation and the documents show."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.jkbootup.search.bench.WalkthroughValues"
}
