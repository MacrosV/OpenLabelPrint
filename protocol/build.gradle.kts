// Licensed under the Apache License, Version 2.0 (protocol/LICENSE).
//
// This module is the whole contract between OpenLabelPrint and the apps that
// print through it. It is Apache-2.0 and depends on nothing but the Android
// platform, so a client of any licence may copy it (design note, decision 5,
// 2026-10-14). It must never depend on another module of this repository.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.macrosv.openlabelprint.protocol"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    buildFeatures {
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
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
