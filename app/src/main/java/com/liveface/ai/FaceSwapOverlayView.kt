package com.liveface.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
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
    private var triangles: List<IntArray> = emptyList()
    private val matrix = Matrix()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 12f * resources.displayMetrics.density
        isFakeBoldText = true
    }

    init { setLayerType(View.LAYER_TYPE_SOFTWARE, null) }

    fun setReference(bitmap: Bitmap, points: List<Pair<Float, Float>>) {
        referenceBitmap = bitmap
        referencePoints = points
        triangles = buildMesh(points)
        invalidate()
    }

    fun updateLiveFace(points: List<Pair<Float, Float>>, width: Int, height: Int) {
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
        if (referencePoints.size < 468 || livePoints.size < 468 ||
            frameWidth <= 0 || frameHeight <= 0 || width <= 0 || height <= 0 ||
            triangles.isEmpty()) return

        val scale = max(width.toFloat() / frameWidth, height.toFloat() / frameHeight)
        val ox = (width - frameWidth * scale) / 2f
        val oy = (height - frameHeight * scale) / 2f

        for (tri in triangles) {
            val src = FloatArray(6)
            val dst = FloatArray(6)
            for (j in 0..2) {
                val k = tri[j]
                val ref = referencePoints[k]
                val live = livePoints[k]
                src[j * 2] = ref.first * source.width
                src[j * 2 + 1] = ref.second * source.height
                dst[j * 2] = frameWidth * (1f - live.first) * scale + ox
                dst[j * 2 + 1] = frameHeight * live.second * scale + oy
            }
            matrix.reset()
            if (!matrix.setPolyToPoly(src, 0, dst, 0, 3)) continue
            path.reset()
            path.moveTo(dst[0], dst[1])
            path.lineTo(dst[2], dst[3])
            path.lineTo(dst[4], dst[5])
            path.close()
            val save = canvas.save()
            canvas.clipPath(path)
            canvas.drawBitmap(source, matrix, paint)
            canvas.restoreToCount(save)
        }
        canvas.drawText("SYNTHETIC AI PREVIEW", 12f, height - 14f, labelPaint)
    }

    // Delaunay triangulation using Bowyer-Watson.
    private fun buildMesh(points: List<Pair<Float, Float>>): List<IntArray> {
        if (points.size < 3) return emptyList()
        data class Pt(val x: Double, val y: Double)
        data class Tri(val a: Int, val b: Int, val c: Int)
        val p = points.map { Pt(it.first.toDouble(), it.second.toDouble()) }.toMutableList()
        val minX = p.minOf { it.x }; val maxX = p.maxOf { it.x }
        val minY = p.minOf { it.y }; val maxY = p.maxOf { it.y }
        val span = maxOf(maxX - minX, maxY - minY, 1.0)
        val cx = (minX + maxX) / 2.0; val cy = (minY + maxY) / 2.0
        val n = p.size
        p.add(Pt(cx - 20 * span, cy - span))
        p.add(Pt(cx, cy + 20 * span))
        p.add(Pt(cx + 20 * span, cy - span))

        fun inCircumcircle(t: Tri, q: Pt): Boolean {
            val a = p[t.a]; val b = p[t.b]; val c = p[t.c]
            val ax = a.x - q.x; val ay = a.y - q.y
            val bx = b.x - q.x; val by = b.y - q.y
            val cx0 = c.x - q.x; val cy0 = c.y - q.y
            val det = (ax * ax + ay * ay) * (bx * cy0 - cx0 * by) -
                (bx * bx + by * by) * (ax * cy0 - cx0 * ay) +
                (cx0 * cx0 + cy0 * cy0) * (ax * by - bx * ay)
            return det > 1e-12
        }

        val tris = mutableListOf(Tri(n, n + 1, n + 2))
        for (i in 0 until n) {
            val bad = tris.filter { inCircumcircle(it, p[i]) }
            val edges = mutableListOf<Pair<Int, Int>>()
            for (t in bad) {
                for (e in listOf(t.a to t.b, t.b to t.c, t.c to t.a)) {
                    val rev = e.second to e.first
                    if (edges.contains(rev)) edges.remove(rev) else edges.add(e)
                }
            }
            tris.removeAll(bad.toSet())
            for (e in edges) tris.add(Tri(e.first, e.second, i))
        }
        return tris.filter { it.a < n && it.b < n && it.c < n }
            .map { intArrayOf(it.a, it.b, it.c) }
    }
}
