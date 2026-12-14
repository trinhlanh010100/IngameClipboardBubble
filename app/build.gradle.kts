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
        versionCode = 38
        versionName = "3.6.21"
    }

    // Audit APK must install beside the existing .preview baseline.
    // Never replace the user's installed stable or preview application.
    buildTypes {
        debug {
            applicationIdSuffix = ".migration"
            versionNameSuffix = "-device-test"
        }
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
