import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Meta Wearables DAT credentials come from local.properties (never committed):
//   mwdat_application_id=<id from the Wearables Developer Center project>
//   mwdat_client_token=<token from the Wearables Developer Center project>
// With no values set, both default to "0", which is what the SDK expects in
// Developer Mode (see INTEGRATION_NOTES.md in the mtg-scanner folder).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.mtgmasterscanner"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mtgmasterscanner"
        minSdk = 29
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0"

        // His phone (S24 Ultra) is arm64 — shipping one ABI keeps the
        // DAT SDK's native libraries from quadrupling the APK size.
        ndk {
            abiFilters += "arm64-v8a"
        }

        // Consumed by the DAT meta-data entries in AndroidManifest.xml.
        manifestPlaceholders["mwdat_application_id"] =
            localProps.getProperty("mwdat_application_id", "0")
        manifestPlaceholders["mwdat_client_token"] =
            localProps.getProperty("mwdat_client_token", "0")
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
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.core:core-ktx:1.13.1")

    // CameraX
    val cameraxVersion = "1.3.4"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    // ML Kit barcode scanning — sealed-product UPCs (live analyzer and
    // still-photo scans from the glasses). Bundled model, fully offline.
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    // ML Kit text recognition — bundled Latin model (works fully offline);
    // reads the card name and the collector info line off the card face.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    // Coil — card art thumbnails (printing picker + deck list)
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Room — on-device database of scanned cards with maintained prices.
    val roomVersion = "2.8.4"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // EXIF orientation for photos captured from the glasses (HEIC path)
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    // Meta Wearables Device Access Toolkit (DAT) — Ray-Ban Meta glasses
    // camera integration (package com.mtgmasterscanner.glasses). Published on
    // Maven Central, so it resolves through the Maven Central mirror
    // configured in settings.gradle.kts; no extra repository is needed.
    // Coordinates per the SDK repo (github.com/meta/meta-wearables-dat-android).
    val mwdatVersion = "1.1.0"
    implementation("com.meta.wearable:mwdat-core:$mwdatVersion")
    implementation("com.meta.wearable:mwdat-camera:$mwdatVersion")
    // Simulated glasses for testing without hardware (debug builds only)
    debugImplementation("com.meta.wearable:mwdat-mockdevice:$mwdatVersion")
}
