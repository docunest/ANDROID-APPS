plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber: Int = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.docunest.hike"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.docunest.hike"
        minSdk = 26
        targetSdk = 30          // the Z1 runs Android 11
        versionCode = buildNumber
        versionName = "1.$buildNumber"
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }
    signingConfigs {
        // Same key as the camper app: its "pause" switch only listens to an app signed with it.
        create("hike") {
            storeFile = file("../hike.keystore"); storeType = "pkcs12"
            storePassword = "campercamper"; keyAlias = "camper"; keyPassword = "campercamper"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("hike") }
        getByName("release") { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("hike") }
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { disable += "ExpiredTargetSdkVersion" }
}

dependencies {
    val camerax = "1.4.2"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.activity:activity:1.9.3")
    testImplementation("junit:junit:4.13.2")
}
