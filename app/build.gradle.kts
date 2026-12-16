plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ru.vasyok.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.absolute.assistant"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0-local"
        ndk { abiFilters += "arm64-v8a" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("dev.ffmpegkit-maintained:llama-android:0.1.1")
}
