// GPL-2.0-or-later (see LICENSE at the repository root).
//
// Plain Kotlin/JVM, like driver-api: a driver is "rows in, printer bytes
// out" and stays testable without Android or a device attached.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":driver-api"))

    @Suppress("UNCHECKED_CAST")
    testImplementation(project.extra["junit4"] as FileCollection)
}
