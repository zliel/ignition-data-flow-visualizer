plugins {
    `java-library`
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

dependencies {
    // Gson (relocated under com.inductiveautomation.ignition.common.gson) comes
    // from the platform; never bundle it into the module.
    compileOnly(libs.ignition.common)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.ignition.common)
}

tasks.test {
    useJUnitPlatform()
}
