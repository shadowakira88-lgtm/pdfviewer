plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.elena.pdfviewer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.elena.pdfviewer"
        minSdk = 26
        targetSdk = 34
        // versionCode datang dari nombor run GitHub Actions supaya sentiasa naik
        val code = (project.findProperty("appVersionCode") as String?)?.toIntOrNull() ?: 1
        versionCode = code
        versionName = "1.0.$code"
    }

    signingConfigs {
        create("release") {
            // Kunci tetap supaya APK baru boleh mengganti APK lama (kemaskini dalam app)
            storeFile = rootProject.file("pdfviewer.jks")
            storePassword = "pdfviewer123"
            keyAlias = "pdfviewer"
            keyPassword = "pdfviewer123"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/LICENSE*", "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES", "META-INF/INDEX.LIST"
            )
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
}
