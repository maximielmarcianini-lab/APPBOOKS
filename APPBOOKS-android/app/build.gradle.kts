plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing is optional: it is only configured when these environment variables
// exist (for example from GitHub Actions secrets). Debug builds never need them.
val releaseKeystore: String? = System.getenv("APPBOOKS_KEYSTORE_FILE")

android {
    namespace = "com.example.pdfreader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.pdfreader"
        minSdk = 21
        targetSdk = 35
        versionCode = 2
        versionName = "2.0"
    }

    signingConfigs {
        // A fixed debug key kept in the repository, so every GitHub Actions build is signed
        // the same way and a new APK installs over the previous one without uninstalling.
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        releaseKeystore?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = System.getenv("APPBOOKS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("APPBOOKS_KEY_ALIAS")
                keyPassword = System.getenv("APPBOOKS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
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

    packaging {
        resources {
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}

dependencies {
    // Versions pinned to releases that still support minSdk 21.
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    // Material 3 widgets (toolbar, cards, slider, dialogs). minSdk 19.
    implementation("com.google.android.material:material:1.12.0")
    // lifecycleScope for coroutines tied to the Activity. minSdk 19.
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Text extraction, table of contents and search (PdfRenderer cannot do these). minSdk 14.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
}
