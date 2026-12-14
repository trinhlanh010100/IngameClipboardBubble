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
        versionCode = 36
        versionName = "3.6.19"
    }

    // Debug APKs are Preview builds so they can be installed alongside the
    // stable app without replacing its package or touching its private data.
    buildTypes {
        debug {
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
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
    testImplementation("junit:junit:4.13.2")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
}
