// The versions match Lotkeeper's Android build (AGP 8.11.1, Kotlin 2.2.20,
// Gradle 8.14) so that this repository builds from the same local cache
// without downloading a second toolchain.
plugins {
    id("com.android.application") version "8.11.1" apply false
    id("com.android.library") version "8.11.1" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
    id("org.jetbrains.kotlin.jvm") version "2.2.20" apply false
}

// JUnit 4 and Hamcrest come from the Gradle distribution itself rather than
// from Maven Central. The rules for Sprint 119 (2026-10-14) forbid builds that
// download anything not already cached on the build machine, and these two
// jars are the only test framework present in that cache. Every module's
// tests use this collection, so moving to `junit:junit:4.13.2` from Maven
// Central later is a one-line change here.
val junit4: FileCollection = files(
    "${gradle.gradleHomeDir}/lib/junit-4.13.2.jar",
    "${gradle.gradleHomeDir}/lib/hamcrest-core-1.3.jar",
)
subprojects {
    extra["junit4"] = junit4
}
