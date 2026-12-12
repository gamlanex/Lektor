pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // NewPipeExtractor (YouTube search + audio streams)
        maven("https://jitpack.io")
    }
}

rootProject.name = "Lektor"
include(":app")
// Piper TTS experiment (separate test app, see pipertest/build.gradle.kts)
include(":pipertest")
