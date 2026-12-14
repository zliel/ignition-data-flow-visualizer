plugins {
    `java-library`
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

dependencies {
    api(projects.common)

    // The SDK jars are supplied by the Ignition Designer at runtime.
    compileOnly(libs.ignition.common)
    compileOnly(libs.ignition.designer.api)
    compileOnly(libs.ignition.client.api)
    compileOnly(libs.ignition.vision.designer.api)
    compileOnly(libs.ignition.vision.client.api)
    compileOnly(libs.ignition.perspective.common)

    compileOnly(libs.google.jsr305)
    // Platform-provided (org.apache.log4j.Logger is part of ClientContext.deserialize).
    compileOnly(libs.log4j)
}
