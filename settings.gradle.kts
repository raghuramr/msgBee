pluginManagement {
    plugins {
        id("com.android.application") version "8.13.0"
        kotlin("jvm") version "2.3.21"
        kotlin("android") version "2.3.21"
        id("org.jetbrains.kotlin.plugin.compose") version "2.3.21"
    }
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}
rootProject.name = "msgBee"
include(":core")

// The Android app needs the Android SDK. Without it the engine can still be built and tested alone.
if (System.getenv("ANDROID_HOME") != null || file("local.properties").exists()) include(":app")
