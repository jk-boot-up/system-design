import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    alias(libs.plugins.spring.boot)
}

group = "com.jkbootup.ids"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

// Benchmarks live apart from the service and from its tests: they are run by hand, on a quiet computer.
val bench: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

dependencies {
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation(libs.testcontainers.core)
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    "benchImplementation"(platform(SpringBootPlugin.BOM_COORDINATES))
    "benchImplementation"("org.postgresql:postgresql")
    "benchImplementation"(libs.jmh.core)
    "benchAnnotationProcessor"(libs.jmh.annotations)
}

tasks.test {
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
    maxHeapSize = "512m"
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

val launcher25 = javaToolchains.launcherFor(java.toolchain)

tasks.register<JavaExec>("microbench") {
    description = "Cost of one identifier inside the process, measured with JMH."
    group = "benchmark"
    classpath = bench.runtimeClasspath
    mainClass = "org.openjdk.jmh.Main"
    javaLauncher = launcher25
    args("CoreBenchmark", "-rf", "json", "-rff", layout.buildDirectory.file("microbench.json").get().asFile.path)
    doFirst { layout.buildDirectory.get().asFile.mkdirs() }
}

tasks.register<JavaExec>("locality") {
    description = "B-tree insertion locality of each kind of identifier in PostgreSQL. Needs the bench database, see tests/performance/locality.sh."
    group = "benchmark"
    classpath = bench.runtimeClasspath
    mainClass = "com.jkbootup.ids.bench.LocalityBenchmark"
    javaLauncher = launcher25
    jvmArgs("-Xmx256m")
}
