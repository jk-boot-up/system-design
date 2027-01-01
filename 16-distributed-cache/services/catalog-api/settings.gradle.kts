// catalog-api is a standalone build: the application that uses the cache. It takes the client library as source from next to it, and
// for its tests the node as well, so that a test runs against real nodes.
rootProject.name = "catalog-api"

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

includeBuild("../cache-client")
includeBuild("../cache-node")
