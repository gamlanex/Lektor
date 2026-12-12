import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// API keys live in local.properties (not in git), e.g.  openai.apiKey=sk-...
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "pl.caraudio.lektor"
    compileSdk = 35

    defaultConfig {
        applicationId = "pl.caraudio.lektor"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1-proto"

        // Default keys baked into the build; a key typed in the app's settings takes precedence.
        buildConfigField("String", "OPENAI_API_KEY", quoted(localProperties.getProperty("openai.apiKey", "")))
        // Piper (sherpa-onnx) native libraries: phones only, keeps the APK smaller.
        ndk { abiFilters += "arm64-v8a" }

        buildConfigField("String", "ANTHROPIC_API_KEY", quoted(localProperties.getProperty("anthropic.apiKey", "")))
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        // NewPipeExtractor needs java.nio APIs below API 33
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        // sherpa-onnx (Piper voice) may be built with a newer Kotlin than this project's 2.0.
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            // Duplicate license/metadata files from the Anthropic SDK's Jackson/Kotlin deps
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module")
        }
    }
}

dependencies {
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")

    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.26.5")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.anthropic:anthropic-java:2.34.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.0.4")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // Drag to reorder books in the "Ułóż" mode.
    implementation("sh.calvin.reorderable:reorderable:2.4.0")

    // On-device Piper voice for "Moje książki". 1.13.x: 2.x dropped the espeak phonemizer Polish voices need.
    // Not in git (48 MB): download sherpa-onnx-1.13.8.aar from github.com/k2-fsa/sherpa-onnx releases into app/libs.
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    // Unpacks the downloaded voice (.tar.bz2).
    implementation("org.apache.commons:commons-compress:1.27.1")

    testImplementation("junit:junit:4.13.2")
}
