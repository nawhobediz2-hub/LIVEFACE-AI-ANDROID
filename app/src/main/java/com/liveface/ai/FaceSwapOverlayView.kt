package com.liveface.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

class FaceSwapOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var referenceBitmap: Bitmap? = null
    private var referencePoints: List<Pair<Float, Float>> = emptyList()
    private var livePoints: List<Pair<Float, Float>> = emptyList()

    private var frameWidth = 0
    private var frameHeight = 0

    private val imageMatrix = Matrix()

    private val imagePaint = Paint(
        Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
    )

    private val facePath = Path()
    private val faceBounds = RectF()

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }

    fun setReference(
        bitmap: Bitmap,
        points: List<Pair<Float, Float>>
    ) {
        referenceBitmap = bitmap
        referencePoints = points
        invalidate()
    }

    fun updateLiveFace(
        points: List<Pair<Float, Float>>,
        width: Int,
        height: Int
    ) {
        livePoints = points
        frameWidth = width
        frameHeight = height
        invalidate()
    }

    fun clearLiveFace() {
        livePoints = emptyList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val source = referenceBitmap ?: return

        if (referencePoints.size < 264 ||
            livePoints.size < 264 ||
            frameWidth <= 0 ||
            frameHeight <= 0
        ) return

        if (width == 0 || height == 0) return

        val sourceIndices = intArrayOf(33, 263, 1)
        val targetIndices = intArrayOf(33, 263, 1)

        val sourceCoordinates = FloatArray(6)
        val targetCoordinates = FloatArray(6)

        for (i in sourceIndices.indices) {
            val index = sourceIndices[i]

            sourceCoordinates[i * 2] =
                referencePoints[index].first * source.width

            sourceCoordinates[i * 2 + 1] =
                referencePoints[index].second * source.height

            val targetX = livePoints[targetIndices[i]].first
            val targetY = livePoints[targetIndices[i]].second

            val scale = max(
                width.toFloat() / frameWidth,
                height.toFloat() / frameHeight
            )

            val offsetX = (width - frameWidth * scale) / 2f
            val offsetY = (height - frameHeight * scale) / 2f

            // Mirror the front-camera preview.
            targetCoordinates[i * 2] =
                (frameWidth * (1f - targetX)) * scale + offsetX

            targetCoordinates[i * 2 + 1] =
                frameHeight * targetY * scale + offsetY
        }

        imageMatrix.reset()

        val mapped = imageMatrix.setPolyToPoly(
            sourceCoordinates,
            0,
            targetCoordinates,
            0,
            3
        )

        if (!mapped) return

        val faceLeft = livePoints[234].first
        val faceRight = livePoints[454].first
        val foreheadY = livePoints[10].second
        val chinY = livePoints[152].second

        val scale = max(
            width.toFloat() / frameWidth,
            height.toFloat() / frameHeight
        )

        val offsetX = (width - frameWidth * scale) / 2f
        val offsetY = (height - frameHeight * scale) / 2f

        val left = frameWidth * (1f - faceRight) * scale + offsetX
        val right = frameWidth * (1f - faceLeft) * scale + offsetX
        val top = frameHeight * foreheadY * scale + offsetY
        val bottom = frameHeight * chinY * scale + offsetY

        faceBounds.set(left, top, right, bottom)

        facePath.reset()
        facePath.addOval(faceBounds, Path.Direction.CW)

        val saveCount = canvas.save()

        canvas.clipPath(facePath)
        canvas.drawBitmap(source, imageMatrix, imagePaint)

        canvas.restoreToCount(saveCount)
    }
}