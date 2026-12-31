import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version comes from gradle.properties (upmeraVersion) or -PupmeraVersion=x.y.z.
val upmeraVersion = (findProperty("upmeraVersion") as String?) ?: "0.0.1"
val upmeraVersionCode = upmeraVersion.split(".").map { it.toInt() }
    .let { (major, minor, patch) -> major * 10_000 + minor * 100 + patch }

android {
    namespace = "com.upmera.camera"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.upmera.camera"
        minSdk = 29
        targetSdk = 35
        versionCode = upmeraVersionCode
        versionName = upmeraVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // GitHub repository whose release manifest the in-app updater checks.
        buildConfigField("String", "UPDATE_REPO", "\"yuchoi-bb/Upmera\"")

        // The face model's runtime (LiteRT) ships native code; phones only.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // The face model is memory-mapped from the APK, so it must stay uncompressed.
    androidResources { noCompress += "tflite" }

    // Two apps from one project. Shared code is in src/main, the rest in src/camera and src/gallery.
    flavorDimensions += "app"
    productFlavors {
        create("camera") {
            dimension = "app"
            buildConfigField("String", "UPDATE_MANIFEST", "\"releases/latest.json\"")
        }
        create("gallery") {
            dimension = "app"
            applicationId = "com.upmera.gallery"
            buildConfigField("String", "UPDATE_MANIFEST", "\"releases/gallery.json\"")
        }
    }

    signingConfigs {
        // Release key from environment variables if given (e.g. CI); otherwise the
        // local debug key. Updates only install over an APK signed with the same key.
        create("release") {
            val keystore = System.getenv("UPMERA_KEYSTORE")
            if (keystore != null) {
                storeFile = file(keystore)
                storePassword = System.getenv("UPMERA_KEYSTORE_PASSWORD") ?: "android"
                keyAlias = System.getenv("UPMERA_KEY_ALIAS") ?: "androiddebugkey"
                keyPassword = System.getenv("UPMERA_KEY_PASSWORD") ?: "android"
            } else {
                initWith(getByName("debug"))
            }
        }
    }

    buildTypes {
        debug {
            ndk { abiFilters += "x86_64" } // emulators
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val camerax = "1.4.2"

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")

    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.runtime:runtime-livedata")

    implementation("androidx.exifinterface:exifinterface:1.3.7")

    // Both apps: face detection (ML Kit) and running networks on the phone (LiteRT)
    implementation("com.google.android.gms:play-services-mlkit-face-detection:17.1.0")
    implementation("com.google.ai.edge.litert:litert:1.4.2")

    // Camera
    "cameraImplementation"("androidx.camera:camera-core:$camerax")
    "cameraImplementation"("androidx.camera:camera-camera2:$camerax")
    "cameraImplementation"("androidx.camera:camera-lifecycle:$camerax")
    "cameraImplementation"("androidx.camera:camera-video:$camerax")
    "cameraImplementation"("androidx.camera:camera-view:$camerax")
    // Document scanner and barcode reading (ML Kit via Google Play services)
    "cameraImplementation"("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
    "cameraImplementation"("com.google.android.gms:play-services-mlkit-barcode-scanning:18.3.1")
    // Face record: Google Photos upload
    "cameraImplementation"("com.google.android.gms:play-services-auth:21.4.0")
    "cameraImplementation"("androidx.work:work-runtime-ktx:2.10.5")

    // Gallery: looking for similar photos in the background
    "galleryImplementation"("androidx.work:work-runtime-ktx:2.10.5")
    // Gallery: background blur, copying text from photos
    "galleryImplementation"("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    "galleryImplementation"("com.google.android.gms:play-services-mlkit-text-recognition-korean:16.0.1")

    testImplementation("junit:junit:4.13.2")
    // Screen tests on a device or emulator: ./gradlew connectedGalleryDebugAndroidTest
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.06.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
