plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ciVersionCode = providers.environmentVariable("GITHUB_RUN_NUMBER")
    .orNull?.toIntOrNull() ?: 4

android {
    namespace = "ru.vasyok.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.absolute.assistant"
        minSdk = 24
        targetSdk = 35
        versionCode = ciVersionCode
        versionName = "0.4.$ciVersionCode"
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        create("stableRelease") {
            val storePath = providers.environmentVariable("ABSOLUTE_KEYSTORE_PATH").orNull
                ?: error("ABSOLUTE_KEYSTORE_PATH is required for a stable release signature")
            storeFile = file(storePath)
            storePassword = providers.environmentVariable("ABSOLUTE_KEYSTORE_PASSWORD").orNull
                ?: error("ABSOLUTE_KEYSTORE_PASSWORD is required")
            keyAlias = providers.environmentVariable("ABSOLUTE_KEY_ALIAS").orNull
                ?: error("ABSOLUTE_KEY_ALIAS is required")
            keyPassword = providers.environmentVariable("ABSOLUTE_KEY_PASSWORD").orNull
                ?: error("ABSOLUTE_KEY_PASSWORD is required")
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("stableRelease")
            isMinifyEnabled = false
        }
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
}
