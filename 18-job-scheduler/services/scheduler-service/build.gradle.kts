import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    alias(libs.plugins.spring.boot)
}

group = "com.jkbootup.scheduler"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

dependencies {
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.postgresql:postgresql")          // compile scope: LISTEN needs PGConnection
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    testImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// The timing wheel next to a heap and the JDK's own scheduler: ./gradlew -q wheelBench
tasks.register<JavaExec>("wheelBench") {
    group = "verification"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.jkbootup.scheduler.bench.WheelBenchmark"
    maxHeapSize = "768m"
}

tasks.test {
    maxHeapSize = "384m"
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
}
