package com.clippaint

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight timeline strip. It draws its cells instead of allocating one Android
 * View per frame, keeping scrolling smooth on longer animations.
 */
class TimelineFrameStrip(
    context: Context,
    private val frames: Int,
    private var selectedFrame: Int,
    private val fps: Int,
    zoomDp: Float,
    private val ruler: Boolean = false,
    private val scrubOnSwipe: Boolean = false,
    private val onSelect: (Int) -> Unit,
    private val onFrameMenu: (Int) -> Unit
) : View(context) {
    private val density = resources.displayMetrics.density
    private val cellWidth = max(8f, zoomDp * density)
    private val rowHeight = 36f * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var downX = 0f
    private var didLongPress = false
    private var scrubStartFrame = 0
    private var scrubDistancePx = 0f

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            downX = e.x
            didLongPress = false
            scrubStartFrame = selectedFrame.coerceAtLeast(0)
            scrubDistancePx = 0f
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val frame = frameAt(e.x)
            if (frame in 0 until frames) onSelect(frame)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            val frame = frameAt(e.x)
            if (frame in 0 until frames) {
                didLongPress = true
                onFrameMenu(frame)
            }
        }

        override fun onScroll(
            e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float
        ): Boolean {
            if (scrubOnSwipe) {
                // Procreate-style one-finger scrub: a left swipe advances time.
                scrubDistancePx += distanceX
                val deltaFrames = (scrubDistancePx / cellWidth).toInt()
                val frame = (scrubStartFrame + deltaFrames).coerceIn(0, frames - 1)
                if (frame != selectedFrame) onSelect(frame)
            }
            return true
        }
    })

    init {
        isClickable = true
        isLongClickable = true
        contentDescription = if (ruler) "Régua da timeline" else "Frames da animação"
    }

    private fun frameAt(x: Float): Int = if (width <= 0) 0 else (x / (width.toFloat() / frames.coerceAtLeast(1))).toInt()

    fun setCurrentFrame(frame: Int) {
        if (selectedFrame != frame) {
            selectedFrame = frame
            invalidate()
        }
    }

    fun offsetForFrame(frame: Int): Int {
        val safeCount = frames.coerceAtLeast(1)
        return (width.toFloat() * frame.coerceIn(0, safeCount) / safeCount).toInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The strip is a scrollable child; cap its width to avoid Android's oversized
        // View limit on projects containing thousands of frames.
        val desired = (frames.coerceAtLeast(1) * cellWidth).toInt()
        val width = min(desired, (9000f * density).toInt())
        val height = (rowHeight).toInt()
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val count = frames.coerceAtLeast(1)
        val effectiveCell = width.toFloat() / count
        val first = max(0, (canvas.clipBounds.left / effectiveCell).toInt() - 1)
        val last = min(count - 1, (canvas.clipBounds.right / effectiveCell).toInt() + 1)
        val h = height.toFloat()
        for (frame in first..last) {
            val left = frame * effectiveCell
            val right = left + effectiveCell - 2f * density
            if (ruler) {
                paint.color = 0xFF24262C.toInt()
                canvas.drawRect(left, 0f, left + effectiveCell, h, paint)
                val major = frame % max(1, fps) == 0
                paint.color = if (major) 0xFFB9BDC7.toInt() else 0xFF666B76.toInt()
                val tickHeight = if (major) 13f * density else 6f * density
                canvas.drawRect(left, h - tickHeight, left + density, h, paint)
                if (major && effectiveCell > 17f * density) {
                    paint.color = 0xFFD7DAE0.toInt()
                    paint.textSize = 9f * density
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText((frame / max(1, fps)).toString(), left + 3f * density, 11f * density, paint)
                }
            } else {
                paint.color = if (frame == selectedFrame) 0xFFCE6C9D.toInt() else 0xFF373A43.toInt()
                canvas.drawRoundRect(
                    RectF(left + density, 3f * density, right, h - 3f * density),
                    5f * density, 5f * density, paint
                )
                paint.color = if (frame == selectedFrame) 0xFFFFEAF3.toInt() else 0xFF626874.toInt()
                paint.strokeWidth = density
                canvas.drawRoundRect(
                    RectF(left + density, 3f * density, right, h - 3f * density),
                    5f * density, 5f * density, paint
                )
                if (effectiveCell >= 23f * density) {
                    paint.color = if (frame == selectedFrame) 0xFFFFFFFF.toInt() else 0xFFCACED7.toInt()
                    paint.textSize = 9f * density
                    paint.textAlign = Paint.Align.CENTER
                    canvas.drawText((frame + 1).toString(), left + effectiveCell * 0.5f, h * 0.62f, paint)
                }
            }
        }
        if (!ruler && selectedFrame in 0 until frames) {
            val x = selectedFrame * effectiveCell + effectiveCell * 0.5f
            paint.color = 0xFFFFB7D3.toInt()
            paint.strokeWidth = 2f * density
            canvas.drawLine(x, 0f, x, h, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = gesture.onTouchEvent(event)
}
