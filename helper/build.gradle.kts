plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Released together with the app, under the same version.
val appVersion = Regex("""val appVersion = "([0-9.]+)"""").find(rootProject.file("app/build.gradle.kts").readText())!!.groupValues[1]
val dev = providers.gradleProperty("dev").isPresent
val releaseKeystore: String? = System.getenv("OMP_KEYSTORE_FILE")?.takeIf { it.isNotEmpty() }

android {
    namespace = "sh.omp.helper"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = if (dev) "sh.omp.helper.dev" else "sh.omp.helper"
        manifestPlaceholders["label"] = if (dev) "omp dev helper" else "@string/app_name"
        minSdk = 30
        targetSdk = 37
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
            // A dev build only has to match the dev build of the app, which is signed for debugging.
            signingConfig = signingConfigs.findByName(if (dev) "debug" else "release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    androidResources { localeFilters += listOf("en", "ko") }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += "META-INF/**" }
}

/** The look and the list of blocked apps are the app's own files, so that the two cannot drift apart. */
abstract class Shared : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val files: ConfigurableFileCollection
    @get:Input
    abstract val folder: Property<String>
    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        val target = output.get().asFile
        target.deleteRecursively()
        for (file in files) {
            val to = target.resolve(folder.get()).resolve(file.name)
            to.parentFile.mkdirs()
            if (file.extension == "kt") to.writeText(file.readText().replace(Regex("import sh\\.omp\\.app\\.R\\b"), "import sh.omp.helper.R")) else file.copyTo(to)
        }
    }
}

androidComponents.onVariants { variant ->
    val source = rootProject.file("app/src/main")
    val name = variant.name.replaceFirstChar(Char::uppercase)
    val code = tasks.register<Shared>("share${name}Code") {
        folder.set("shared")
        files.from(
            listOf("Theme", "Parts", "Select", "Haptics", "Planet", "Logo", "Turn").map { source.resolve("java/sh/omp/app/ui/$it.kt") },
            source.resolve("java/sh/omp/app/screen/BlockedApps.kt"),
        )
    }
    variant.sources.kotlin!!.addGeneratedSourceDirectory(code, Shared::output)
    val fonts = tasks.register<Shared>("share${name}Licenses") {
        folder.set("licenses")
        files.from(listOf("Pretendard", "JetBrainsMono").map { source.resolve("assets/licenses/$it-OFL.txt") })
    }
    variant.sources.assets!!.addGeneratedSourceDirectory(fonts, Shared::output)
    for (kind in listOf("font" to "ttf", "drawable" to "xml")) {
        val task = tasks.register<Shared>("share$name${kind.first.replaceFirstChar(Char::uppercase)}") {
            folder.set(kind.first)
            files.from(if (kind.first == "font") fileTree(source.resolve("res/font")) else source.resolve("res/drawable/ic_notify.xml"))
        }
        variant.sources.res!!.addGeneratedSourceDirectory(task, Shared::output)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // Used under Apache-2.0, see NOTICE. Its files are checked against gradle/verification-metadata.xml.
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    // Bundled so that pairing does not need the hidden com.android.org.conscrypt.
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
}
