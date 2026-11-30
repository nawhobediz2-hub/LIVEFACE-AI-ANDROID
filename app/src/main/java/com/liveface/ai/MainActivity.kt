package com.liveface.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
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
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var faceStatus: TextView
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var faceDetector: FaceDetector

    private var referenceFaceReady = false

    private val photoPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->

            if (uri == null) {
                findViewById<TextView>(R.id.photoStatus).text =
                    "No photo selected"
                return@registerForActivityResult
            }

            val status = findViewById<TextView>(R.id.photoStatus)
            status.text = "Analyzing reference face..."

            try {
                val image = InputImage.fromFilePath(this, uri)

                faceDetector.process(image)
                    .addOnSuccessListener { faces ->
                        referenceFaceReady = faces.isNotEmpty()

                        status.text = if (faces.isEmpty()) {
                            "No face found. Choose another photo."
                        } else {
                            "Reference face ready. ${faces.size} face(s) detected."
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
            if (granted) startCamera()
            else faceStatus.text = "Camera permission required."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        faceStatus = findViewById(R.id.faceStatus)

        cameraExecutor = Executors.newSingleThreadExecutor()

        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(
                FaceDetectorOptions.PERFORMANCE_MODE_FAST
            )
            .setLandmarkMode(
                FaceDetectorOptions.LANDMARK_MODE_ALL
            )
            .setClassificationMode(
                FaceDetectorOptions.CLASSIFICATION_MODE_ALL
            )
            .enableTracking()
            .build()

        faceDetector = FaceDetection.getClient(options)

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

        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)

        future.addListener({
            val provider = future.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(
                    ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                )
                .build()

            analysis.setAnalyzer(cameraExecutor) { proxy ->
                detectFaces(proxy)
            }

            try {
                provider.unbindAll()

                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    preview,
                    analysis
                )

                faceStatus.text = "Starting facial analysis..."

            } catch (error: Exception) {
                faceStatus.text =
                    "Camera error: ${error.localizedMessage}"
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun detectFaces(proxy: ImageProxy) {
        val mediaImage = proxy.image

        if (mediaImage == null) {
            proxy.close()
            return
        }

        val input = InputImage.fromMediaImage(
            mediaImage,
            proxy.imageInfo.rotationDegrees
        )

        faceDetector.process(input)
            .addOnSuccessListener { faces ->
                runOnUiThread {
                    if (faces.isEmpty()) {
                        faceStatus.text = "No face detected."
                    } else {
                        faceStatus.text = buildFaceReport(faces.first())
                    }
                }
            }
            .addOnFailureListener { error ->
                runOnUiThread {
                    faceStatus.text =
                        "Detection error: ${error.localizedMessage}"
                }
            }
            .addOnCompleteListener {
                proxy.close()
            }
    }

    private fun buildFaceReport(face: Face): String {
        val smile = face.smilingProbability
            ?.let { "${(it * 100).toInt()}%" } ?: "Unavailable"

        val leftEye = face.leftEyeOpenProbability
            ?.let { "${(it * 100).toInt()}%" } ?: "Unavailable"

        val rightEye = face.rightEyeOpenProbability
            ?.let { "${(it * 100).toInt()}%" } ?: "Unavailable"

        val yaw = face.headEulerAngleY.toInt()
        val pitch = face.headEulerAngleX.toInt()
        val roll = face.headEulerAngleZ.toInt()

        val referenceStatus = if (referenceFaceReady) {
            "Reference photo loaded"
        } else {
            "No reference photo loaded"
        }

        return """
            LIVE FACE TRACKING

            $referenceStatus

            Smile: $smile
            Left eye open: $leftEye
            Right eye open: $rightEye

            Head left/right: ${yaw}°
            Head up/down: ${pitch}°
            Head tilt: ${roll}°

            Tracking ID: ${face.trackingId ?: "Active"}
        """.trimIndent()
    }

    override fun onDestroy() {
        super.onDestroy()

        if (::faceDetector.isInitialized) {
            faceDetector.close()
        }

        if (::cameraExecutor.isInitialized) {
            cameraExecutor.shutdown()
        }
    }
}