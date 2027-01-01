// cache-node is a standalone build. It shares one thing with its clients, the ring and the protocol, and takes that from the library.
// next to it as source, so both sides are always built from the same definition.
rootProject.name = "cache-node"

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

includeBuild("../cache-client")
