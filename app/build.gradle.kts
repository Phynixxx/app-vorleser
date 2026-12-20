plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Versionsnummer: Minuten seit dem 1.1.2026 (UTC). Steigt mit jedem Build, egal ob lokal oder auf GitHub,
// damit ein neuer Build immer als Update über den alten installiert werden kann.
// Auf GitHub setzt der Workflow APP_VERSION_CODE und APP_VERSION_NAME, damit Release und APK zusammenpassen.
val appVersionCode: Int = System.getenv("APP_VERSION_CODE")?.toIntOrNull()
    ?: ((System.currentTimeMillis() / 60_000L) - 29_453_760L).toInt()
val appVersionName: String = System.getenv("APP_VERSION_NAME") ?: "lokal-$appVersionCode"

android {
    namespace = "de.yorrick.appvorleser"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.yorrick.appvorleser"
        minSdk = 29
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        getByName("debug") {
            // Auf GitHub zeigt DEBUG_KEYSTORE_PATH auf Yorricks Debug-Schlüssel aus dem Secret.
            // Lokal nimmt Android Studio wie gewohnt den Standard-Schlüssel aus ~/.android.
            System.getenv("DEBUG_KEYSTORE_PATH")?.let { path ->
                storeFile = file(path)
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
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
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    testImplementation("junit:junit:4.13.2")
}
