plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.ingameclipboardbubble"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.ingameclipboardbubble"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "3.3.5"
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
}
