plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("app.cash.paparazzi") version "1.3.5"
}

android {
    namespace = "com.androidwatch.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.androidwatch.launcher"
        // Both watches are Android 8.1 or newer.
        minSdk = 26
        targetSdk = 34
        versionCode = 11
        versionName = "1.8"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    // Wi-Fi/cell-based location for the weather (the M99 Mini has Play Services).
    implementation("com.google.android.gms:play-services-location:21.3.0")
    // Play Services pulls in an old Fragment library; this newer one is needed by registerForActivityResult.
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    // QR scanner for the Claude setup code.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // Jarvis: talks to Claude (official Anthropic Java SDK, works from Kotlin).
    implementation("com.anthropic:anthropic-java:3.3.0")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
