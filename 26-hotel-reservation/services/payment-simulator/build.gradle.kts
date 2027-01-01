plugins { java }

group = "com.jkbootup.hotel"
version = "0.1.0"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt()) }
}

// No framework: the JDK's own HTTP server is enough for five endpoints and starts in a fraction of a second.
dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation(libs.assertj)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.jar { manifest { attributes("Main-Class" to "com.jkbootup.hotel.payments.PaymentSimulator") } }

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "128m"
}
