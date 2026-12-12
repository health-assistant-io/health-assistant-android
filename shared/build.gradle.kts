// KMP shared core (composite build; consumed by app/android via includeBuild).
// C1 / B-lite v2 spike: kotlin("multiplatform") with jvm() + linuxX64().
// commonMain = platform-neutral models + state machines; jvmMain = BridgeClient
// (kotlin-sdk is JVM-only), HTTP, storage. The app still consumes the jvm()
// variant through the composite build. See app/android/AGENTS.md "module map".
plugins {
    kotlin("multiplatform") version "2.3.20"
    kotlin("plugin.serialization") version "2.3.20"
}

group = "io.healthassistant"
version = "0.1.0"

kotlin {
    jvm {
        compilerOptions {
            // JVM 11 bytecode so the Android :app (Java 11 compat) can consume it.
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
    }
    linuxX64()

    sourceSets {
        commonMain.dependencies {
            api("io.healthassistant:bridge-models:0.6.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            api("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
        }
        jvmMain.dependencies {
            implementation("io.healthassistant:kotlin-sdk:0.6.0")
            // The shared transport layer owns the bridge HttpClient engine
            // (Retry-After gate, read coalescing, cold-start budget).
            implementation("io.ktor:ktor-client-core:3.6.2")
            implementation("io.ktor:ktor-client-cio:3.6.2")
        }
        jvmTest.dependencies {
            implementation("junit:junit:4.13.2")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
            implementation("io.ktor:ktor-client-mock:3.6.2")
        }
    }
}
