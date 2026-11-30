package com.liveface.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var faceStatus: TextView
    private lateinit var faceSwapOverlay: FaceSwapOverlayView
    private lateinit var cameraExecutor: ExecutorService

    private var faceLandmarker: FaceLandmarker? = null
    private var referenceLandmarker: FaceLandmarker? = null

    private var referenceBitmap: Bitmap? = null
    private var referencePoints: List<Pair<Float, Float>> = emptyList()

    @Volatile
    private var referenceFaceReady = false

    private var lastTimestamp = 0L

    private val photoPicker =
        registerForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri: Uri? ->

            val status = findViewById<TextView>(R.id.photoStatus)

            if (uri == null) {
                status.text = "No photo selected"
                return@registerForActivityResult
            }

            status.text = "Loading reference photo..."

            cameraExecutor.execute {

                var bitmap: Bitmap? = null
                var mpImage: MPImage? = null

                try {

                    // Read dimensions before decoding the image.
                    val bounds = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }

                    contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    } ?: throw Exception("Cannot read selected photo")

                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                        throw Exception("Invalid image")
                    }

                    // Reduce large photos before loading into memory.
                    var sampleSize = 1

                    while (
                        maxOf(
                            bounds.outWidth / sampleSize,
                            bounds.outHeight / sampleSize
                        ) > 1024
                    ) {
                        sampleSize *= 2
                    }

                    val options = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }

                    bitmap = contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    } ?: throw Exception("Could not load photo")

                    val landmarker = referenceLandmarker
                        ?: throw Exception("Reference engine unavailable")

                    mpImage = BitmapImageBuilder(bitmap!!).build()

                    val result = landmarker.detect(mpImage!!)
                    val faces = result.faceLandmarks()

                    if (faces.isEmpty()) {
                        throw Exception("No face found. Choose a clear face photo.")
                    }

                    val points = faces.first().map {
                        Pair(it.x(), it.y())
                    }

                    val newBitmap = bitmap!!
                    bitmap = null

                    runOnUiThread {

                        if (isFinishing || isDestroyed) {
                            newBitmap.recycle()
                            return@runOnUiThread
                        }

                        val oldBitmap = referenceBitmap

                        referenceBitmap = newBitmap
                        referencePoints = points
                        referenceFaceReady = true

                        faceSwapOverlay.setReference(
                            newBitmap,
                            points
                        )

                        if (oldBitmap !== newBitmap) {
                            oldBitmap?.recycle()
                        }

                        status.text =
                            "Reference photo ready. ${points.size} landmarks detected."
                    }

                } catch (error: Exception) {

                    bitmap?.recycle()

                    runOnUiThread {
                        referenceFaceReady = false
                        referencePoints = emptyList()
                        faceSwapOverlay.clearLiveFace()

                        status.text =
                            "Photo error: ${error.localizedMessage}"
                    }

                } finally {
                    mpImage?.close()
                }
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
        faceSwapOverlay = findViewById(R.id.faceSwapOverlay)

        cameraExecutor = Executors.newSingleThreadExecutor()

        setupFaceLandmarkers()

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

    private fun setupFaceLandmarkers() {

        try {

            val baseOptions = BaseOptions.builder()
                .setModelAssetPath("face_landmarker.task")
                .build()

            val liveOptions =
                FaceLandmarker.FaceLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.VIDEO)
                    .setNumFaces(1)
                    .setOutputFaceBlendshapes(true)
                    .setOutputFacialTransformationMatrixes(true)
                    .build()

            val referenceOptions =
                FaceLandmarker.FaceLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.IMAGE)
                    .setNumFaces(1)
                    .setOutputFaceBlendshapes(true)
                    .build()

            faceLandmarker =
                FaceLandmarker.createFromOptions(this, liveOptions)

            referenceLandmarker =
                FaceLandmarker.createFromOptions(this, referenceOptions)

            faceStatus.text = "Face tracking engines ready."

        } catch (error: Exception) {

            faceStatus.text =
                "Engine error: ${error.localizedMessage}"
        }
    }

    private fun startCamera() {

        val future = ProcessCameraProvider.getInstance(this)

        future.addListener({

            try {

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

                provider.unbindAll()

                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    preview,
                    analysis
                )

                faceStatus.text = "Live camera tracking started."

            } catch (error: Exception) {

                faceStatus.text =
                    "Camera error: ${error.localizedMessage}"
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(proxy: ImageProxy) {

        var sourceBitmap: Bitmap? = null
        var rotatedBitmap: Bitmap? = null
        var mpImage: MPImage? = null

        try {

            val landmarker = faceLandmarker ?: return

            sourceBitmap = Bitmap.createBitmap(
                proxy.width,
                proxy.height,
                Bitmap.Config.ARGB_8888
            )

            val plane = proxy.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride

            val pixels = IntArray(proxy.width * proxy.height)

            for (y in 0 until proxy.height) {
                for (x in 0 until proxy.width) {

                    val index = y * rowStride + x * pixelStride

                    val r = buffer.get(index).toInt() and 0xFF
                    val g = buffer.get(index + 1).toInt() and 0xFF
                    val b = buffer.get(index + 2).toInt() and 0xFF
                    val a = buffer.get(index + 3).toInt() and 0xFF

                    pixels[y * proxy.width + x] =
                        (a shl 24) or
                        (r shl 16) or
                        (g shl 8) or b
                }
            }

            sourceBitmap.setPixels(
                pixels,
                0,
                proxy.width,
                0,
                0,
                proxy.width,
                proxy.height
            )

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

            mpImage = BitmapImageBuilder(rotatedBitmap!!).build()

            val timestamp = SystemClock.uptimeMillis()
                .coerceAtLeast(lastTimestamp + 1)

            lastTimestamp = timestamp

            val result =
                landmarker.detectForVideo(mpImage!!, timestamp)

            val faces = result.faceLandmarks()

            if (faces.isEmpty()) {

                runOnUiThread {
                    faceSwapOverlay.clearLiveFace()
                    faceStatus.text = "No live face detected."
                }

            } else {

                val livePoints = faces.first().map {
                    Pair(it.x(), it.y())
                }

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

                val frameWidth = rotatedBitmap!!.width
                val frameHeight = rotatedBitmap!!.height

                runOnUiThread {

                    if (referenceFaceReady) {
                        faceSwapOverlay.updateLiveFace(
                            livePoints,
                            frameWidth,
                            frameHeight
                        )
                    } else {
                        faceSwapOverlay.clearLiveFace()
                    }

                    faceStatus.text = """
                        LIVE FACE TRACKING

                        Reference photo: ${if (referenceFaceReady) "Ready" else "Not selected"}

                        Facial landmarks: ${livePoints.size}

                        Mouth movement: $jawText

                        Tracking: Active
                    """.trimIndent()
                }
            }

        } catch (error: Exception) {

            runOnUiThread {
                faceStatus.text =
                    "Tracking error: ${error.localizedMessage}"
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

        faceLandmarker?.close()
        referenceLandmarker?.close()

        referenceBitmap?.recycle()

        if (::cameraExecutor.isInitialized) {
            cameraExecutor.shutdown()
        }

        super.onDestroy()
    }
}