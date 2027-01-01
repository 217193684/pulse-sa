plugins { id("com.android.application") }

val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "za.co.tvremote"
    compileSdk = 35
    defaultConfig {
        applicationId = "za.co.tvremote"
        minSdk = 26
        targetSdk = 35
        versionCode = build
        versionName = "1.0.$build"
    }
    // One fixed key, so each new APK installs over the last one and keeps your TV paired.
    signingConfigs {
        create("fixed") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes { release { signingConfig = signingConfigs.getByName("fixed"); isMinifyEnabled = false } }
    lint { disable += setOf("TrustAllX509TrustManager", "CustomX509TrustManager") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
