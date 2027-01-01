plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.personal.invoicerenamer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.personal.invoicerenamer"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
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
}

dependencies {
    // PDF text extraction, bundled inside the app (no extra install needed)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
}
