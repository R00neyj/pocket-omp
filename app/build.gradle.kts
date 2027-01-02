plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The release tag is this with a "v" in front; see docs/release.md.
val appVersion = "0.1.16"
// -Pdev builds an app of its own, to try things beside the real one without touching its data.
val dev = providers.gradleProperty("dev").isPresent
val releaseKeystore: String? = System.getenv("OMP_KEYSTORE_FILE")?.takeIf { it.isNotEmpty() }

android {
    namespace = "sh.omp.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        // Must stay exactly as long as "com.termux": package binaries are relocated in place.
        applicationId = if (dev) "sh.omp.dev" else "sh.omp.app"
        manifestPlaceholders["label"] = if (dev) "omp dev" else "@string/app_name"
        minSdk = 30
        // 29+ forbids exec() of files in the app data directory, which is where omp lives.
        targetSdk = 28
        versionCode = appVersion.split('.').map { it.toInt() }.let { (major, minor, patch) -> major * 10000 + minor * 100 + patch }
        versionName = appVersion
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = file(releaseKeystore)
            storePassword = System.getenv("OMP_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("OMP_KEY_ALIAS")
            keyPassword = System.getenv("OMP_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            // Without the key the APK is built unsigned, which cannot be installed.
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    // Libraries ship strings in about 80 languages; the app's own resources have these two.
    androidResources { localeFilters += listOf("en", "ko") }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { disable += "ExpiredTargetSdkVersion" }
    packaging { resources.excludes += "META-INF/*" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.13")
    testImplementation("junit:junit:4.13.2")
}
