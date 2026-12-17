plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ciVersionCode = providers.environmentVariable("GITHUB_RUN_NUMBER")
    .orNull?.toIntOrNull() ?: 4

// Release signing is optional in CI. Debug builds and tests must not require
// a private keystore to exist in the GitHub runner.
val signingStorePath = providers.environmentVariable("ABSOLUTE_KEYSTORE_PATH").orNull
val signingStorePassword = providers.environmentVariable("ABSOLUTE_KEYSTORE_PASSWORD").orNull
val signingKeyAlias = providers.environmentVariable("ABSOLUTE_KEY_ALIAS").orNull
val signingKeyPassword = providers.environmentVariable("ABSOLUTE_KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(signingStorePath, signingStorePassword, signingKeyAlias, signingKeyPassword)
    .all { !it.isNullOrBlank() }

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
        if (hasReleaseSigning) {
            create("stableRelease") {
                storeFile = file(signingStorePath!!)
                storePassword = signingStorePassword!!
                keyAlias = signingKeyAlias!!
                keyPassword = signingKeyPassword!!
            }
        }
    }

    buildTypes {
        getByName("release") {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("stableRelease")
            }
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
