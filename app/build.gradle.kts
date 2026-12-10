import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "id.gesturetab"
    compileSdk = 35

    defaultConfig {
        applicationId = "id.gesturetab"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    }
    androidResources {
        // Model MediaPipe dibaca langsung dari assets, jangan dikompres
        noCompress += listOf("task", "tflite")
    }
}

// ---------------------------------------------------------------------------
// Download model MediaPipe Gesture Recognizer otomatis sebelum build.
// Kalau download gagal (misal offline), taruh manual file-nya di
// app/src/main/assets/gesture_recognizer.task
// ---------------------------------------------------------------------------
val gestureModelUrl =
    "https://storage.googleapis.com/mediapipe-models/gesture_recognizer/gesture_recognizer/float16/1/gesture_recognizer.task"
val gestureModelFile = layout.projectDirectory.file("src/main/assets/gesture_recognizer.task").asFile

val downloadGestureModel by tasks.registering {
    description = "Download model MediaPipe gesture_recognizer.task ke assets"
    outputs.file(gestureModelFile)
    onlyIf { !gestureModelFile.exists() }
    doLast {
        gestureModelFile.parentFile.mkdirs()
        URI(gestureModelUrl).toURL().openStream().use { input ->
            gestureModelFile.outputStream().use { output -> input.copyTo(output) }
        }
        println("Model tersimpan di: ${gestureModelFile.absolutePath}")
    }
}

tasks.named("preBuild") { dependsOn(downloadGestureModel) }

dependencies {
    val cameraxVersion = "1.4.1"
    val lifecycleVersion = "2.8.7"

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-service:$lifecycleVersion")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:$lifecycleVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")

    implementation("com.google.mediapipe:tasks-vision:0.10.20")

    testImplementation("junit:junit:4.13.2")
}
