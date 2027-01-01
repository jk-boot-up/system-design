// The runner is a standalone build with two programs in one jar: the agent (talks to judge-service) and the sandbox supervisor (starts submissions).
// They share the wire format between them, and nothing with judge-service except its HTTP API.
rootProject.name = "runner"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
