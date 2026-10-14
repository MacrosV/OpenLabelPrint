pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    // Resolve the Android and Kotlin plugin ids straight to the artifacts that
    // implement them. Plugin *markers* are a separate download per id, and the
    // build machine's cache holds the implementations but not the markers for
    // `com.android.library` or `org.jetbrains.kotlin.jvm`; Sprint 119's rules
    // (2026-10-14) forbid downloading what is not cached.
    resolutionStrategy {
        eachPlugin {
            when {
                requested.id.namespace == "com.android" ->
                    useModule("com.android.tools.build:gradle:${requested.version}")
                requested.id.id.startsWith("org.jetbrains.kotlin.") ->
                    useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:${requested.version}")
            }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "OpenLabelPrint"

// protocol: the Apache-2.0 client contract (AIDL, constants, PROTOCOL.md).
// driver-api: the GPL interface every printer driver implements.
// app: the OpenLabelPrint app and its print service.
include(":protocol", ":driver-api", ":app")
include(":drivers:dymo-labelwriter")
