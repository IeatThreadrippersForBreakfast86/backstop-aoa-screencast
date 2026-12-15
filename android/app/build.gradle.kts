plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.pixelcast.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.pixelcast.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.1.2"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // No native libraries, no AndroidX: the app builds with the Kotlin stdlib only.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    // Intentionally empty. PixelCast uses only Android platform APIs so that it can be
    // installed on a restricted profile with no Google services and no support libraries.
}
