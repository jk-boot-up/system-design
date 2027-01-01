import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    alias(libs.plugins.spring.boot)
}

group = "com.jkbootup.maps"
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
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.apache.kafka:kafka-clients")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    testImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.kafka)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile> { options.encoding = "UTF-8"; options.compilerArgs.add("-parameters") }

tasks.test {
    maxHeapSize = "640m"
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
    testLogging { events("failed", "skipped"); showStandardStreams = project.hasProperty("showOutput") }
}

// The algorithm comparison behind design/14-capacity-and-performance.md: ./gradlew routingBench
tasks.register<JavaExec>("routingBench") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.jkbootup.maps.bench.RoutingBench"
    jvmArgs("-Xmx900m", "-XX:+UseSerialGC")
}

// The comparison of arrival-time models by length of trip: ./gradlew etaBench
tasks.register<JavaExec>("etaBench") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.jkbootup.maps.bench.EtaBench"
    jvmArgs("-Xmx700m", "-XX:+UseSerialGC")
}
