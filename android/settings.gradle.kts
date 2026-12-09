pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// Composite build: the KMP shared core at ../shared (group io.healthassistant).
includeBuild("../shared")

// Composite build: the Kotlin bridge SDK (group io.healthassistant, module bridge).
// Default resolves from the sibling core/ checkout (two-repo model). CI and
// other layouts override with HA_KOTLIN_SDK_DIR (docs/dev/development.md).
val kotlinSdkDir =
    providers.environmentVariable("HA_KOTLIN_SDK_DIR").orNull
        ?: "../../core/integrations/health-assistant-bridge/kotlin-sdk"
includeBuild(kotlinSdkDir)

// Composite build: the pure wire models (C1 / B-lite v2), so :bridge-models:…
// is addressable from the app root and `shared` resolves the models in
// commonMain. Derived from the SDK location so HA_KOTLIN_SDK_DIR stays the one
// override; the bridge-models build sits next to the SDK build.
includeBuild("$kotlinSdkDir/../bridge-models")

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Health Assistant"
include(":app", ":baselineprofile")
