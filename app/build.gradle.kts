plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val buildNum = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
val enableAbiSplits = providers.gradleProperty("enableAbiSplits").orNull?.toBoolean() ?: false
val signingProfile = providers.gradleProperty("signingProfile").orNull ?: "stable"

android {
    namespace = "com.mariaray.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mariaray.app"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNum
        versionName = "2.$buildNum"
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("stable") {
            storeFile = file("${rootDir}/signing/mariaray.jks")
            storePassword = "MariaRay2024!"
            keyAlias = "mariaray"
            keyPassword = "MariaRay2024!"
        }
        create("market") {
            storeFile = file("${rootDir}/signing/mariaray-market.jks")
            storePassword = "MariaRayMarket2024!"
            keyAlias = "mariaray_market"
            keyPassword = "MariaRayMarket2024!"
        }
        create("play") {
            storeFile = file("${rootDir}/signing/mariaray-play.jks")
            storePassword = "MariaRayPlay2024!"
            keyAlias = "mariaray_play"
            keyPassword = "MariaRayPlay2024!"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName(signingProfile)
        }
    }

    if (enableAbiSplits) {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "armeabi-v7a", "x86_64")
                isUniversalApk = true
            }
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
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libxray.so"
            keepDebugSymbols += "**/libsingbox.so"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Jetpack Compose (Material 3)
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3:1.3.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.4")
    implementation("androidx.navigation:navigation-compose:2.8.3")

    // Room Persistence (KSP)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Preferences DataStore
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Pure-Kotlin/Java QR code bitmap generation
    implementation("com.google.zxing:core:3.5.3")
}
