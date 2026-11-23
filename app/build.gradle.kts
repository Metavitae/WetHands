plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.metavitae.wethands"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.metavitae.wethands"
        minSdk = 30
        targetSdk = 34
        versionCode = 83
        versionName = "0.83"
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
        }
        create("circle") {
            dimension = "who"
            applicationIdSuffix = ".tester"
            resValue("string", "app_name", "Handloft Test")
            buildConfigField("boolean", "TESTER", "true")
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
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("debug") }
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
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test> { testLogging { showStandardStreams = true; events("passed", "failed") } }
