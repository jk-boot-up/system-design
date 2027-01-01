plugins {
    application
}

group = "com.jkbootup.scheduler"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

application {
    mainClass = "com.jkbootup.scheduler.worker.Main"
}

dependencies {
    implementation(platform(libs.spring.boot.bom))
    implementation(libs.jackson)
    testImplementation(platform(libs.spring.boot.bom))
    testImplementation(libs.junit)
    testImplementation(libs.assertj)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    maxHeapSize = "256m"
    useJUnitPlatform()
}
