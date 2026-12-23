plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose") // Video → FI
}

// Each CI build gets a higher versionCode; Car home installs newer ones itself (core/OwnApps) from the "dock-home-v<N>" releases.
val buildNumber: Int = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.docunest.dock.home"
    compileSdk = 35
    ndkVersion = "27.2.12479018" // Video → Screen (cpp/)

    defaultConfig {
        // Its own app next to Dock (com.docunest.dock): either can break without taking the other down.
        applicationId = "com.docunest.dock.home"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "2.$buildNumber"
        // The head unit and the test emulators are both 64-bit ARM.
        ndk { abiFilters += (project.findProperty("abi") as String?) ?: "arm64-v8a" } // -Pabi=x86_64: the emulator test
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=none" } }
        buildConfigField("String", "SERVER_URL", "\"${project.findProperty("serverUrl") ?: "https://map-pal-mike-base.vercel.app"}\"") // -PserverUrl= for tests
        buildConfigField("String", "UPDATE_REPO", "\"docunest/ANDROID-APPS\"")
        buildConfigField("String", "KINO_URL", "\"${project.findProperty("kinoUrl") ?: "https://map-pal-mike-base.vercel.app"}\"") // -PkinoUrl= for tests
    }

    signingConfigs {
        // Dock's key: the old Dock hands over, and answers as the backup, only to apps signed with it.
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
    buildFeatures { buildConfig = true; compose = true; prefab = true }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Routes without internet (MIT, github.com/abrensch/brouter v1.7.11, used unmodified).
    implementation(files("libs/brouter-1.7.11-all.jar"))
    // Video → FI (fi/): its screens and player.
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // Draws map tiles from offline OpenStreetMap files (LGPL-3.0, used unmodified).
    for (m in listOf("mapsforge-core", "mapsforge-map", "mapsforge-map-reader", "mapsforge-map-android", "mapsforge-themes"))
        implementation("org.mapsforge:$m:0.25.0") { exclude(group = "net.sf.kxml") } // Android has its own XML parser
    // The network dashboard's map (core/NetDashActivity).
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    // Encryption for the AirPlay receiver (cpp/).
    implementation("io.github.vvb2060.ndk:boringssl:20251124")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213") // Android's own is an empty stub in unit tests
}
