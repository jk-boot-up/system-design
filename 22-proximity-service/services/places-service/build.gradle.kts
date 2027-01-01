import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    alias(libs.plugins.spring.boot)
}

group = "com.jkbootup.proximity"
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
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.postgresql:postgresql")                       // compile scope: the seed uses the driver's COPY API
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    testImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    maxHeapSize = "512m"
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
}

// The index comparison in plain Java; with -PjdbcUrl=... the same questions to PostGIS.
//   ./gradlew bench            ./gradlew bench -PjdbcUrl=jdbc:postgresql://localhost:21232/places
tasks.register<JavaExec>("bench") {
    group = "verification"
    description = "Compares the spatial indexes on the generated world"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.jkbootup.proximity.bench.IndexBench"
    maxHeapSize = "900m"
    jvmArgs("-XX:+UseSerialGC")
    args(listOfNotNull(project.findProperty("jdbcUrl")?.toString()))
}
