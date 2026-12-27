plugins {
    kotlin("multiplatform") version "2.4.0"
    kotlin("plugin.serialization") version "2.4.0"
    `maven-publish`
}

group = "org.plantaludum"
// A release publishes with `-PreleaseVersion=X.Y.Z`. Any other build gets the last released
// version, read from ../VERSION, followed by `-SNAPSHOT`, so that it is never mistaken for a
// release.
version = providers.gradleProperty("releaseVersion").orNull
    ?: (providers.fileContents(layout.projectDirectory.file("../VERSION")).asText.get().trim() + "-SNAPSHOT")

repositories {
    mavenCentral()
}

// Versions aligned with the consuming `mobile` KMP app (gradle/libs.versions.toml).
val ktorVersion = "3.5.0"
val coroutinesVersion = "1.10.2"
val serializationVersion = "1.11.0"

kotlin {
    jvm()
    iosArm64()
    iosSimulatorArm64()
    iosX64()

    jvmToolchain(17)

    sourceSets {
        commonMain.dependencies {
            // `api` for types exposed on the SDK's public surface (PlantaludumClient
            // engine/config params, generated `HttpResponse<T>`, suspend functions,
            // and the Bearer auth plugin used by `tokenProvider`) so consumers get
            // them transitively at compile time.
            api("io.ktor:ktor-client-core:$ktorVersion")
            api("io.ktor:ktor-client-auth:$ktorVersion")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:$serializationVersion")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutinesVersion")
            // Internal wiring only.
            implementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")
            implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutinesVersion")
            implementation("io.ktor:ktor-client-mock:$ktorVersion")
        }
        // JVM (and Android, which consumes the JVM artifact) use the OkHttp engine.
        jvmMain.dependencies {
            implementation("io.ktor:ktor-client-okhttp:$ktorVersion")
        }
        // iOS uses the Darwin engine (NSURLSession).
        iosMain.dependencies {
            implementation("io.ktor:ktor-client-darwin:$ktorVersion")
        }
    }
}

// The Kotlin Multiplatform plugin creates the publications automatically
// (root module + one per target, plus sources). We only customise the POM.
publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("Plantaludum API Kotlin SDK")
            description.set(
                "Kotlin Multiplatform client SDK for the Plantaludum REST API, " +
                    "generated from its OpenAPI specification."
            )
            url.set("https://github.com/plantaludum/api")
            licenses {
                license {
                    name.set("The Apache License, Version 2.0")
                    url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                }
            }
        }
    }
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/plantaludum/api")
            credentials {
                username = (project.findProperty("gpr.user") as String?)
                    ?: System.getenv("GITHUB_ACTOR")
                password = (project.findProperty("gpr.key") as String?)
                    ?: System.getenv("GITHUB_TOKEN")
            }
        }
    }
}
