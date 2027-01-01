// cache-client is the library that both sides of the wire use: the ring, the cluster map and the protocol must be the same on both,
// or a client and a node would disagree about who owns a key. The other two builds include it with includeBuild.
rootProject.name = "cache-client"

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
