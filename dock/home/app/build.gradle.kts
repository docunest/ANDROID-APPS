plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Each CI build gets a higher versionCode; Dock (v1) installs newer ones from the "dock-home-v<N>" releases.
val buildNumber: Int = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.docunest.dock.home"
    compileSdk = 35

    defaultConfig {
        // Its own app next to Dock (com.docunest.dock): either can break without taking the other down.
        applicationId = "com.docunest.dock.home"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "2.$buildNumber"
    }

    signingConfigs {
        // Dock's key: Dock lets only apps signed with it use HomeLink (status, fixing, a few root commands).
        create("dock") {
            storeFile = file("../../dock.keystore")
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
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("dock")
        }
    }

    packaging {
        resources.excludes += listOf("kotlin/**", "**/*.kotlin_builtins", "kotlin-tooling-metadata.json", "META-INF/*.version", "META-INF/*.kotlin_module")
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Routes without internet (MIT, github.com/abrensch/brouter v1.7.11, used unmodified).
    implementation(files("libs/brouter-1.7.11-all.jar"))
    // Draws map tiles from offline OpenStreetMap files (LGPL-3.0, used unmodified).
    for (m in listOf("mapsforge-core", "mapsforge-map", "mapsforge-map-reader", "mapsforge-map-android", "mapsforge-themes"))
        implementation("org.mapsforge:$m:0.25.0") { exclude(group = "net.sf.kxml") } // Android has its own XML parser
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213") // Android's own is an empty stub in unit tests
}
