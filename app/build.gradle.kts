// GPL-2.0-or-later (see LICENSE at the repository root).
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.macrosv.openlabelprint"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.macrosv.openlabelprint"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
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
    implementation(project(":protocol"))
    implementation(project(":driver-api"))
    implementation(project(":drivers:dymo-labelwriter"))

    @Suppress("UNCHECKED_CAST")
    testImplementation(project.extra["junit4"] as FileCollection)
}
