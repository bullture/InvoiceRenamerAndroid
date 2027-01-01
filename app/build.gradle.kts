plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("kotlin-kapt") // Room annotation processor
}

android {
    namespace = "com.personal.invoicekeeper"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.personal.invoicekeeper"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        // CI writes a fixed debug key here from the DEBUG_KEYSTORE_B64 secret, so every build has the
        // same signature: updates install over each other and Google backups restore. Passwords and
        // alias stay the standard debug ones. Without the file, Gradle's per-machine debug key is used.
        getByName("debug") {
            val fixed = rootProject.file("ci-debug.keystore")
            if (fixed.exists()) storeFile = fixed
        }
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
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.10" // matches Kotlin 1.9.22
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

// Versions pinned to releases that still build against compileSdk 34 / AGP 8.2.
dependencies {
    // PDF text extraction for the invoice renamer
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-ktx:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // UI: Jetpack Compose + Material 3
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")

    // Local receipt storage
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")

    // Background receipt lookups with retries
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // Camera + QR decoding (bundled model: works offline, no Play Services needed)
    implementation("androidx.camera:camera-core:1.3.1")
    implementation("androidx.camera:camera-camera2:1.3.1")
    implementation("androidx.camera:camera-lifecycle:1.3.1")
    implementation("androidx.camera:camera-view:1.3.1")
    implementation("com.google.mlkit:barcode-scanning:17.2.0")
    // QR encoding for the rebuilt QR in the receipt PDF (ML Kit only decodes). Apache 2.0.
    implementation("com.google.zxing:core:3.5.3")
}
