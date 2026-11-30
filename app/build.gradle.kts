import java.net.URL
import java.io.InputStream

plugins {
id("com.android.application")
id("org.jetbrains.kotlin.android")
}

android {
namespace = "com.liveface.ai"
compileSdk = 35

defaultConfig {
    applicationId = "com.liveface.ai"
    minSdk = 26
    targetSdk = 35
    versionCode = 3
    versionName = "1.2"
}

compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlinOptions {
    jvmTarget = "17"
}

}

dependencies {
implementation("androidx.core:core-ktx:1.15.0")
implementation("androidx.appcompat:appcompat:1.7.0")
implementation("com.google.android.material:material:1.12.0")
implementation("androidx.activity:activity-ktx:1.9.3")

implementation("androidx.camera:camera-core:1.4.1")
implementation("androidx.camera:camera-camera2:1.4.1")
implementation("androidx.camera:camera-lifecycle:1.4.1")
implementation("androidx.camera:camera-view:1.4.1")

implementation("com.google.mlkit:face-detection:16.1.7")
implementation("com.google.mediapipe:tasks-vision:1.1.1")

}

tasks.register("downloadFaceLandmarkerModel") {
val modelFile = file("src/main/assets/face_landmarker.task")

outputs.file(modelFile)

doLast {
    if (!modelFile.exists()) {
        modelFile.parentFile.mkdirs()

        URL(
            "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task"
        ).openStream().use { input: InputStream ->
            modelFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
    }
}

}

tasks.named("preBuild") {
dependsOn("downloadFaceLandmarkerModel")
}