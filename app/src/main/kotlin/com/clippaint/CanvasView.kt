package com.clippaint

import android.content.Context
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Superficie do canvas: a renderizacao (OpenGL ES 3) e feita no motor nativo; aqui so repassamos os toques. */
class CanvasView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    var onTouchStart: (() -> Unit)? = null
    /** Notifies overlays after native canvas navigation or drawing input. */
    var onTouchUpdate: ((MotionEvent) -> Unit)? = null
    var animationTouchInterceptor: ((MotionEvent) -> Boolean)? = null
    private var touchBuffer = ByteBuffer.allocateDirect(64 * java.lang.Double.BYTES)
        .order(ByteOrder.nativeOrder())
    private var touchData = touchBuffer.asDoubleBuffer()

    init {
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        Native.surfaceCreated(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        Native.requestRender()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Native.surfaceDestroyed()
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (animationTouchInterceptor?.invoke(ev) == true) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                parent?.requestDisallowInterceptTouchEvent(true)
                onTouchStart?.invoke()
            }
            onTouchUpdate?.invoke(ev)
            return true
        }
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
            onTouchStart?.invoke()
        }
        val n = ev.pointerCount
        val hist = if (action == MotionEvent.ACTION_MOVE) ev.historySize else 0
        val required = 4 + n * (6 + hist * 4)
        if (touchData.capacity() < required) {
            val newCapacity = maxOf(required, touchData.capacity() * 2)
            touchBuffer = ByteBuffer.allocateDirect(newCapacity * java.lang.Double.BYTES)
                .order(ByteOrder.nativeOrder())
            touchData = touchBuffer.asDoubleBuffer()
        }
        val data = touchData
        data.position(0)
        data.put(action.toDouble())
        data.put(ev.actionIndex.toDouble())
        data.put(n.toDouble())
        data.put(ev.eventTime / 1000.0)
        var pos = 4
        for (i in 0 until n) {
            data.put(ev.getPointerId(i).toDouble())
            data.put(ev.getToolType(i).toDouble())
            data.put(ev.getX(i).toDouble())
            data.put(ev.getY(i).toDouble())
            data.put(ev.getPressure(i).toDouble())
            data.put(hist.toDouble())
            pos += 6
            for (h in 0 until hist) {
                data.put(ev.getHistoricalX(i, h).toDouble())
                data.put(ev.getHistoricalY(i, h).toDouble())
                data.put(ev.getHistoricalPressure(i, h).toDouble())
                data.put(ev.getHistoricalEventTime(h) / 1000.0)
                pos += 4
            }
        }
        Native.touch(touchBuffer, pos)
        onTouchUpdate?.invoke(ev)
        return true
    }
}
