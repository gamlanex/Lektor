// Stand-alone test app for on-device Piper TTS (sherpa-onnx). Separate applicationId: installs next to
// Lektor and never touches it. The engine AAR is not in git (55 MB): put sherpa-onnx-*.aar into libs/.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "pl.caraudio.pipertest"
    compileSdk = 35

    defaultConfig {
        applicationId = "pl.caraudio.pipertest"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += "arm64-v8a" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        // The AAR may be built with a newer Kotlin than this project's 2.0.
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
}
