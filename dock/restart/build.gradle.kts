plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Restart: a tiny app of its own (owner, 2026-12-22) that restarts the head unit even when every launcher is broken.
val buildNumber: Int = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.docunest.restart"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.docunest.restart"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.$buildNumber"
    }
    signingConfigs {
        // Dock's key: Dock's HomeLink (one of the ways to restart) answers only apps signed with it.
        create("dock") {
            storeFile = file("../dock.keystore")
            storePassword = "dockdock"
            keyAlias = "dock"
            keyPassword = "dockdock"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("dock") }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("dock")
        }
    }
    packaging { resources.excludes += listOf("kotlin/**", "**/*.kotlin_builtins", "kotlin-tooling-metadata.json", "META-INF/*.version", "META-INF/*.kotlin_module") }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
