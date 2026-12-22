plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// CI passes its run number; the app updates itself from the "fi-v<N>" releases.
val buildNumber: Int = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.docunest.fi"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.docunest.fi"
        minSdk = 26
        targetSdk = 34 // 35 would cut downloads off after 6 hours a day
        versionCode = buildNumber
        versionName = "1.$buildNumber"
        buildConfigField("String", "KINO_URL", "\"${project.findProperty("kinoUrl") ?: "https://map-pal-mike-base.vercel.app"}\"") // -PkinoUrl= for tests
        buildConfigField("String", "UPDATE_REPO", "\"docunest/ANDROID-APPS\"")
    }

    signingConfigs {
        create("fi") {
            storeFile = file("../fi.keystore")
            storePassword = "fifififi"
            keyAlias = "fi"
            keyPassword = "fifififi"
        }
    }

    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("fi") }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("fi")
        }
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    buildFeatures { buildConfig = true; compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // Android's own is an empty stub in unit tests
}
