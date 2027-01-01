// storage-node uses only the JDK at run time: 7 of them have to fit beside everything else on one small computer.
plugins {
    java
}

group = "com.jkbootup.objects"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

dependencies {
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.jar {
    archiveFileName = "storage-node.jar"
    manifest { attributes("Main-Class" to "com.jkbootup.objects.node.StorageNode") }
}

tasks.test {
    useJUnitPlatform {
        if (!project.hasProperty("withContainers")) excludeTags("containers")
    }
}
