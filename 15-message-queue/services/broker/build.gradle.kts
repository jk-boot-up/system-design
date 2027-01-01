plugins {
    application
}

group = "com.jkbootup.queue"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

dependencies {
    // Only the admin HTTP side (JSON) and logging use libraries. The log, the protocol and replication are plain JDK.
    implementation(libs.jackson)
    implementation(libs.logback)

    testImplementation(libs.junit)
    testImplementation(libs.testcontainers)
    testRuntimeOnly(libs.junit.launcher)
}

application {
    mainClass = "com.jkbootup.queue.cli.Main"
    applicationName = "queue"
}

tasks.withType<JavaCompile> { options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-try,-this-escape", "-Werror")) }

tasks.test {
    // The container tests start the installed distribution inside a plain Java image.
    dependsOn(tasks.installDist)
    systemProperty("queue.dist", layout.buildDirectory.dir("install/queue").get().asFile.path)
    maxHeapSize = "512m"
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
    testLogging { events("failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
