plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.metavitae.wethands"
    // 36 since Dec 20 (Google Play needs apps to target Android 16); the founder and tester builds still target 34
    compileSdk = 36

    defaultConfig {
        applicationId = "com.metavitae.wethands"
        minSdk = 30
        targetSdk = 34
        versionCode = 101
        versionName = "1.01"
        // Real phones only (Oct 30): the x86 copy of the hand tracker is for computer emulators and was 21 MB of the APK.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Two apps from the same code (founder, Oct 28): FOUNDER = the founder's own build (no internet at all, self-test,
    // lab) and TESTER (flavor "circle") = "Handloft Test" for the VIP Circle testers (internet only to check the invite code and send the
    // report; no self-test, no lab). Its own app id, so both can sit on the same phone.
    buildFeatures { buildConfig = true }
    flavorDimensions += "who"
    productFlavors {
        create("founder") {
            dimension = "who"
            resValue("string", "app_name", "Handloft")
            buildConfigField("boolean", "TESTER", "false")
            buildConfigField("boolean", "PLAY", "false")
        }
        create("circle") {
            dimension = "who"
            applicationIdSuffix = ".tester"
            resValue("string", "app_name", "Handloft Test")
            buildConfigField("boolean", "TESTER", "true")
            buildConfigField("boolean", "PLAY", "false")
        }
        // PLAY (Dec 20, founder: package com.kithe.handloft): the Google Play app. No internet, no UPDATE button, no self
        // switch-on, no lab, no adb test door; targets Android 16 (API 36) as Play requires. Its own app id, so it can sit
        // beside the founder's Handloft on a test phone.
        create("play") {
            dimension = "who"
            applicationId = "com.kithe.handloft"
            targetSdk = 36
            resValue("string", "app_name", "Handloft")
            buildConfigField("boolean", "TESTER", "false")
            buildConfigField("boolean", "PLAY", "true")
        }
    }

    // Test-only key (not a release key) kept in the repo so every CI build can
    // update-install over the previous one on the test phones.
    signingConfigs {
        getByName("debug") {
            storeFile = file("wethands-debug.jks")
            storePassword = "android"
            keyAlias = "wethands"
            keyPassword = "android"
        }
    }
    // The Play upload key (Dec 25): never in this repo. CI writes it from the repo's secrets; without it the .aab stays unsigned.
    val uploadKey = System.getenv("UPLOAD_KEY_FILE")
    if (uploadKey != null) signingConfigs.create("upload") {
        storeFile = file(uploadKey)
        storePassword = System.getenv("UPLOAD_KEY_PASSWORD")
        keyAlias = "handloft"
        keyPassword = System.getenv("UPLOAD_KEY_PASSWORD")
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("debug") }
        getByName("release") { isMinifyEnabled = false; signingConfig = signingConfigs.findByName("upload") }
    }
    // The hand model is read straight from the APK, so it must stay uncompressed.
    androidResources { noCompress += "task" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.activity:activity-ktx:1.9.0")
    // Play app only (Dec 25): Google refuses native files not made for 16 KB memory pages; these are the first versions
    // that are (0.10.26.1 also keeps 32-bit phones). The founder's build stays on the hand tracker his signs were tuned on.
    "playImplementation"("com.google.mediapipe:tasks-vision:0.10.26.1")
    val playCamerax = "1.4.2"
    "playImplementation"("androidx.camera:camera-core:$playCamerax")
    "playImplementation"("androidx.camera:camera-camera2:$playCamerax")
    "playImplementation"("androidx.camera:camera-lifecycle:$playCamerax")
    // The one payment (Dec 26). Google takes only version 8 or newer; it talks to the Play Store app, not the internet.
    "playImplementation"("com.android.billingclient:billing:8.3.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test> { testLogging { showStandardStreams = true; events("passed", "failed") } }
