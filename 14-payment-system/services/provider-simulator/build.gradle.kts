plugins {
    application
}

group = "com.jkbootup.payment"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

dependencies {
    implementation(libs.jackson)
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.launcher)
}

application {
    mainClass = "com.jkbootup.payment.provider.ProviderSimulator"
}

tasks.test {
    systemProperty("junit.jupiter.execution.timeout.default", "90 s")          // a hang is a failing test with a name
    useJUnitPlatform()
}
