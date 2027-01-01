plugins {
    application
}

group = "com.jkbootup.judge"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

application {
    mainClass = "com.jkbootup.judge.runner.agent.Agent"
}

dependencies {
    // Only the agent uses it. The sandbox supervisor is plain JDK: the less code runs beside a hostile program, the better.
    implementation(libs.jackson.databind)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj)
    testImplementation(libs.testcontainers)
    testRuntimeOnly(libs.junit.launcher)
}

// The containment tests run the real sandbox image, so that image is built before them.
val sandboxImage = tasks.register<Exec>("sandboxImage") {
    commandLine("docker", "build", "--target", "sandbox", "-t", "online-judge/sandbox:0.1.0", ".")
}

tasks.test {
    val withContainers = project.hasProperty("withContainers")
    useJUnitPlatform {
        if (!withContainers) excludeTags("containers")
    }
    if (withContainers) dependsOn(sandboxImage)
    systemProperty("seccomp.profile", file("sandbox/seccomp.json").path)
    testLogging { events("failed"); showStandardStreams = withContainers; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
