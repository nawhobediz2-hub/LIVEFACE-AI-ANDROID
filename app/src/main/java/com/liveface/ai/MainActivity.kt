package com.liveface.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

private lateinit var previewView: PreviewView
private lateinit var faceStatus: TextView
private lateinit var cameraExecutor: ExecutorService
private lateinit var referenceDetector: FaceDetector

private var faceLandmarker: FaceLandmarker? = null
private var referenceFaceReady = false
private var lastTimestamp = 0L

private val photoPicker =
    registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->

        val status = findViewById<TextView>(R.id.photoStatus)

        if (uri == null) {
            status.text = "No photo selected"
            return@registerForActivityResult
        }

        status.text = "Analyzing reference photo..."

        try {
            val image = InputImage.fromFilePath(this, uri)

            referenceDetector.process(image)
                .addOnSuccessListener { faces ->
                    referenceFaceReady = faces.isNotEmpty()

                    status.text = if (faces.isEmpty()) {
                        "No face found. Choose another photo."
                    } else {
                        "Reference photo ready. ${faces.size} face(s) detected."
                    }
                }
                .addOnFailureListener { error ->
                    referenceFaceReady = false
                    status.text =
                        "Photo analysis failed: ${error.localizedMessage}"
                }

        } catch (error: Exception) {
            referenceFaceReady = false
            status.text =
                "Cannot open photo: ${error.localizedMessage}"
        }
    }

private val cameraPermission =
    registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCamera()
        } else {
            faceStatus.text = "Camera permission required."
        }
    }

override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_main)

    previewView = findViewById(R.id.previewView)
    faceStatus = findViewById(R.id.faceStatus)

    cameraExecutor = Executors.newSingleThreadExecutor()

    val detectorOptions =
        FaceDetectorOptions.Builder()
            .setPerformanceMode(
                FaceDetectorOptions.PERFORMANCE_MODE_FAST
            )
            .build()

    referenceDetector =
        FaceDetection.getClient(detectorOptions)

    setupFaceLandmarker()

    findViewById<Button>(R.id.choosePhoto).setOnClickListener {
        photoPicker.launch("image/*")
    }

    findViewById<Button>(R.id.overlayButton).setOnClickListener {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } else {
            ContextCompat.startForegroundService(
                this,
                Intent(this, OverlayService::class.java)
            )
        }
    }

    if (
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    ) {
        startCamera()
    } else {
        cameraPermission.launch(Manifest.permission.CAMERA)
    }
}

private fun setupFaceLandmarker() {
    try {
        val baseOptions =
            BaseOptions.builder()
                .setModelAssetPath("face_landmarker.task")
                .build()

        val options =
            FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(1)
                .setOutputFaceBlendshapes(true)
                .setOutputFacialTransformationMatrixes(true)
                .build()

        faceLandmarker =
            FaceLandmarker.createFromOptions(this, options)

        faceStatus.text = "AI facial landmark engine ready."

    } catch (error: Exception) {
        faceStatus.text =
            "AI engine initialization failed: ${error.localizedMessage}"
    }
}

private fun startCamera() {
    val future = ProcessCameraProvider.getInstance(this)

    future.addListener({
        val provider = future.get()

        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }

        val analysis =
            ImageAnalysis.Builder()
                .setBackpressureStrategy(
                    ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                )
                .setOutputImageFormat(
                    ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888
                )
                .build()

        analysis.setAnalyzer(cameraExecutor) { proxy ->
            analyzeFrame(proxy)
        }

        try {
            provider.unbindAll()

            provider.bindToLifecycle(
                this,
                CameraSelector.DEFAULT_FRONT_CAMERA,
                preview,
                analysis
            )

            faceStatus.text = "Starting AI face tracking..."

        } catch (error: Exception) {
            faceStatus.text =
                "Camera error: ${error.localizedMessage}"
        }

    }, ContextCompat.getMainExecutor(this))
}

private fun analyzeFrame(proxy: ImageProxy) {
    var sourceBitmap: Bitmap? = null
    var rotatedBitmap: Bitmap? = null
    var mpImage: com.google.mediapipe.framework.image.MPImage? = null

    try {
        val landmarker = faceLandmarker

        if (landmarker == null) {
            runOnUiThread {
                faceStatus.text = "AI face engine is not ready."
            }
            return
        }

        sourceBitmap = Bitmap.createBitmap(
            proxy.width,
            proxy.height,
            Bitmap.Config.ARGB_8888
        )

        val buffer = proxy.planes[0].buffer
        buffer.rewind()
        sourceBitmap.copyPixelsFromBuffer(buffer)

        val matrix = Matrix().apply {
            postRotate(
                proxy.imageInfo.rotationDegrees.toFloat()
            )
        }

        rotatedBitmap = Bitmap.createBitmap(
            sourceBitmap,
            0,
            0,
            sourceBitmap.width,
            sourceBitmap.height,
            matrix,
            true
        )

        mpImage = BitmapImageBuilder(rotatedBitmap).build()

        val timestamp =
            SystemClock.uptimeMillis().coerceAtLeast(lastTimestamp + 1)

        lastTimestamp = timestamp

        val result =
            landmarker.detectForVideo(mpImage, timestamp)

        val faces = result.faceLandmarks()

        if (faces.isEmpty()) {
            runOnUiThread {
                faceStatus.text = "No face detected."
            }
        } else {
            val landmarkCount = faces.first().size

            val blendshapes =
                result.faceBlendshapes().orElse(emptyList())

            val jawOpen =
                blendshapes.firstOrNull()
                    ?.firstOrNull {
                        it.categoryName() == "jawOpen"
                    }
                    ?.score()

            val jawText = jawOpen?.let {
                "${(it * 100).toInt()}%"
            } ?: "Unavailable"

            val referenceStatus =
                if (referenceFaceReady) {
                    "Reference photo loaded"
                } else {
                    "No reference photo loaded"
                }

            runOnUiThread {
                faceStatus.text = """
                    LIVE AI FACE LANDMARK TRACKING

                    $referenceStatus

                    Faces detected: ${faces.size}

                    3D facial landmarks: $landmarkCount

                    Facial expression tracking: Active

                    Mouth opening: $jawText

                    Face transformation data: Available
                """.trimIndent()
            }
        }

    } catch (error: Exception) {
        runOnUiThread {
            faceStatus.text =
                "Face tracking error: ${error.localizedMessage}"
        }

    } finally {
        mpImage?.close()

        rotatedBitmap?.let {
            if (it !== sourceBitmap) it.recycle()
        }

        sourceBitmap?.recycle()
        proxy.close()
    }
}

override fun onDestroy() {
    super.onDestroy()

    faceLandmarker?.close()
    referenceDetector.close()

    if (::cameraExecutor.isInitialized) {
        cameraExecutor.shutdown()
    }
}

}