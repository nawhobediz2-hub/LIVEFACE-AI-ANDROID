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

    private val photoPicker =
    registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->

        if (uri == null) {
            findViewById<TextView>(R.id.photoStatus).text =
                "No photo selected"
            return@registerForActivityResult
        }

        val status = findViewById<TextView>(R.id.photoStatus)
        status.text = "Analyzing reference photo..."

        try {
            val image = InputImage.fromFilePath(this, uri)

            faceDetector.process(image)
                .addOnSuccessListener { faces ->
                    status.text = if (faces.isEmpty()) {
                        "No face found. Choose another photo."
                    } else {
                        "Reference photo ready: ${faces.size} face(s) detected."
                    }
                }
                .addOnFailureListener { error ->
                    status.text =
                        "Photo analysis failed: ${error.localizedMessage}"
                }

        } catch (error: Exception) {
            status.text =
                "Cannot open photo: ${error.localizedMessage}"
        }
    }
        

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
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
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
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

            analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                detectFaces(imageProxy)
            }

            try {
                provider.unbindAll()
                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    preview,
                    analysis
                )
                faceStatus.text = "Face detector starting..."
            } catch (e: Exception) {
                faceStatus.text = "Camera error: ${e.localizedMessage}"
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
                    faceStatus.text = if (faces.isEmpty()) {
                        "No face detected. Position your face in the camera."
                    } else {
                        val face = faces.first()
                        "Detected ${faces.size} face(s) • " +
                            "Face size: ${face.boundingBox.width()} × " +
                            "${face.boundingBox.height()} • Tracking: " +
                            "${face.trackingId ?: "Active"}"
                    }
                }
            }
            .addOnFailureListener {
                runOnUiThread {
                    faceStatus.text = "Detection error: ${it.localizedMessage}"
                }
            }
            .addOnCompleteListener {
                proxy.close()
            }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::faceDetector.isInitialized) faceDetector.close()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
    }
}