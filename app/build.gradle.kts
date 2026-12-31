plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.skynet.jarvis"
    compileSdk = 35

    buildFeatures { buildConfig = true }

    defaultConfig {
        applicationId = "com.skynet.jarvis"
        minSdk = 31          // Android 12+ (S25 Ultra ships Android 15)
        targetSdk = 35
        versionCode = 10
        versionName = "0.10.0"
        buildConfigField("String", "AUTHOR", "\"Akash Kumar Yadav\"")
        buildConfigField("String", "COPYRIGHT", "\"© 2026 Akash Kumar Yadav. All rights reserved.\"")
        manifestPlaceholders["author"] = "Akash Kumar Yadav"
        // S25 Ultra is arm64 — skip the other 6 ABIs (cuts the APK by ~100 MB).
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // FR-42: ART ignores Baseline Profiles in debuggable apps. A release build signed with the same
            // (debug) key installs over app-debug.apk's data-compatible signer and gets the profile.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // Model files must not be compressed so MediaPipe can memory-map them.
    androidResources { noCompress += listOf("task", "tflite") }
}

dependencies {
    // AndroidX basics
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // FR-42: installs the hand-written Baseline Profile (src/main/baseline-prof.txt) on first launch — sideloaded
    // APKs get no Play cloud profile, so startup and first frames would otherwise run interpreted/JIT.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // Local database (rules, memory, places, transactions)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Wake word ("Convict") — offline keyword spotting
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")

    // On-device LLM (Gemma) + hand tracking
    implementation("com.google.mediapipe:tasks-genai:0.10.24")
    implementation("com.google.mediapipe:tasks-vision:0.10.20")

    // Camera for gestures
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1") // PreviewView for Debug → Gestures

    // Geofencing ("I'm at my regular shop")
    implementation("com.google.android.gms:play-services-location:21.3.0")

    // Neural voice: the sherpa-onnx native engine is NOT bundled (it contains GPL-3.0 espeak-ng); it is a
    // consented, SHA-256-pinned download (see models.ModelCatalog.voiceEngine). Its Kotlin JNI wrapper
    // (Apache-2.0) is vendored in src/main/java/com/k2fsa/sherpa/onnx/Tts.kt.
    // Unpacks the downloaded voice archives (.tar.bz2) — Apache-2.0.
    implementation("org.apache.commons:commons-compress:1.27.1")

    testImplementation("junit:junit:4.13.2")
}
