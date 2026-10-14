// GPL-2.0-or-later (see LICENSE at the repository root).
//
// Plain Kotlin/JVM with no Android dependency: a driver is "rows in, printer
// bytes out", and keeping Android out lets every driver be unit-tested on
// the JVM (design note, decision 4, 2026-10-14).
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
    @Suppress("UNCHECKED_CAST")
    testImplementation(project.extra["junit4"] as FileCollection)
}
