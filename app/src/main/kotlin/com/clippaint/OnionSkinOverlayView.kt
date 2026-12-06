package com.clippaint

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.View
import kotlin.math.roundToInt

/** Draws transparent neighboring drawings in the exact document-to-canvas transform. */
internal class OnionSkinOverlayView(context: Context) : View(context) {
    internal data class Layer(
        val bitmap: Bitmap,
        val tint: Int,
        val opacity: Float
    )

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val transform = Matrix()
    private var layers: List<Layer> = emptyList()

    init {
        isClickable = false
        isFocusable = false
        setWillNotDraw(false)
    }

    fun setLayers(next: List<Layer>) {
        layers = next.filter { !it.bitmap.isRecycled && it.opacity > 0f }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (layers.isEmpty()) return

        val docWidth = Native.docWidth().coerceAtLeast(1).toFloat()
        val docHeight = Native.docHeight().coerceAtLeast(1).toFloat()
        val topLeft = Native.docToScreen(0f, 0f)
        val topRight = Native.docToScreen(docWidth, 0f)
        val bottomRight = Native.docToScreen(docWidth, docHeight)
        val bottomLeft = Native.docToScreen(0f, docHeight)
        if (topLeft.size < 2 || topRight.size < 2 || bottomRight.size < 2 || bottomLeft.size < 2) return

        val destination = floatArrayOf(
            topLeft[0], topLeft[1],
            topRight[0], topRight[1],
            bottomRight[0], bottomRight[1],
            bottomLeft[0], bottomLeft[1]
        )

        for (layer in layers) {
            val bitmap = layer.bitmap
            if (bitmap.isRecycled) continue
            val source = floatArrayOf(
                0f, 0f,
                bitmap.width.toFloat(), 0f,
                bitmap.width.toFloat(), bitmap.height.toFloat(),
                0f, bitmap.height.toFloat()
            )
            if (!transform.setPolyToPoly(source, 0, destination, 0, 4)) continue

            drawPaint.alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
            drawPaint.colorFilter = PorterDuffColorFilter(layer.tint, PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(bitmap, transform, drawPaint)
        }

        drawPaint.colorFilter = null
        drawPaint.alpha = 255
    }
}
