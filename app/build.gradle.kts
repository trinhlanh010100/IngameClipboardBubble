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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        targetSdk = 35
        versionCode = 57
        versionName = "3.6.40"
    }

    val migrationStorePath = System.getenv("ICB_KEYSTORE_PATH")
    signingConfigs {
        create("migration") {
            if (!migrationStorePath.isNullOrBlank()) {
                storeFile = file(migrationStorePath)
                storePassword = System.getenv("ICB_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ICB_KEY_ALIAS")
                keyPassword = System.getenv("ICB_KEY_PASSWORD")
            }
        }
    }

    // The migration APK uses a distinct package so the tested legacy app and
    // its private data remain untouched while JSON backup data is imported.
    buildTypes {
        debug {
            applicationIdSuffix = ".migration"
            versionNameSuffix = "-migration"
            signingConfig = if (migrationStorePath.isNullOrBlank())
                signingConfigs.getByName("debug")
            else signingConfigs.getByName("migration")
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
    // Use a real JSON implementation in JVM tests instead of Android android.jar stubs.
    testImplementation("org.json:json:20240303")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
