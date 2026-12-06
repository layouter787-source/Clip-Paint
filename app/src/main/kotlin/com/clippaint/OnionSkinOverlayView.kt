package com.clippaint

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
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
    private var frameMask: Bitmap? = null
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    init {
        isClickable = false
        isFocusable = false
        setWillNotDraw(false)
    }

    fun setLayers(next: List<Layer>, activeFrameMask: Bitmap?) {
        layers = next.filter { !it.bitmap.isRecycled && it.opacity > 0f }
        if (frameMask !== activeFrameMask) {
            val previous = frameMask
            frameMask = activeFrameMask?.takeUnless { it.isRecycled }
            if (previous != null && !previous.isRecycled) previous.recycle()
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val mask = frameMask?.takeUnless { it.isRecycled }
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

        val sourceFor = { bitmap: Bitmap ->
            floatArrayOf(
                0f, 0f,
                bitmap.width.toFloat(), 0f,
                bitmap.width.toFloat(), bitmap.height.toFloat(),
                0f, bitmap.height.toFloat()
            )
        }

        val checkpoint = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        for (layer in layers) {
            val bitmap = layer.bitmap
            if (bitmap.isRecycled) continue
            if (!transform.setPolyToPoly(sourceFor(bitmap), 0, destination, 0, 4)) continue

            drawPaint.alpha = (layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
            drawPaint.colorFilter = PorterDuffColorFilter(layer.tint, PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(bitmap, transform, drawPaint)
        }

        // Punch out opaque pixels from the active drawing so onion drawings remain behind it.
        if (mask != null && !mask.isRecycled && transform.setPolyToPoly(sourceFor(mask), 0, destination, 0, 4)) {
            drawPaint.colorFilter = null
            drawPaint.alpha = 255
            canvas.drawBitmap(mask, transform, maskPaint)
        }

        drawPaint.colorFilter = null
        drawPaint.alpha = 255
        canvas.restoreToCount(checkpoint)
    }
}
}