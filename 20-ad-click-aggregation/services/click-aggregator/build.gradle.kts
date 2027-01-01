plugins {
    application
}

group = "com.jkbootup.adclicks"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

application {
    mainClass = "com.jkbootup.adclicks.aggregator.Main"
}

dependencies {
    implementation(platform(libs.boot.versions))
    implementation(libs.kafka.clients)
    implementation(libs.jackson)
    implementation(libs.hikari)
    implementation(libs.flyway.core)
    implementation(libs.micrometer.prometheus)
    runtimeOnly(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.logback)

    testImplementation(libs.junit)
    testImplementation(libs.assertj)
    testImplementation(libs.testcontainers.kafka)
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.withType<JavaCompile> { options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-processing", "-Werror")) }

tasks.test {
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
        excludeTags("benchmark")
    }
    maxHeapSize = "512m"
}

// Measures the in-process core: ./gradlew benchmark
tasks.register<JavaExec>("benchmark") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.jkbootup.adclicks.aggregator.core.CoreBenchmark"
    jvmArgs("-Xmx1g", "-XX:+UseSerialGC")
}
