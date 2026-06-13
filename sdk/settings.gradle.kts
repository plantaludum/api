plugins {
    // Lets Gradle auto-provision the JDK declared by the Java toolchain below.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// Standalone Gradle build nested inside the (Maven-based) `api` repository.
// Its own settings file bounds the build so it never interferes with `pom.xml`.
rootProject.name = "plantaludum-api-kotlin-sdk"
