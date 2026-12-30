plugins {
    id("com.android.application")
}

android {
    namespace = "sh.omp.helper"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "sh.omp.helper"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += "META-INF/**" }
}

dependencies {
    // Used under Apache-2.0, see NOTICE.
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    // Bundled so that pairing does not need the hidden com.android.org.conscrypt.
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
}
