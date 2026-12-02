package com.clippaint

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Touch-friendly flipbook controls connected to the native canvas project files. */
class AnimationTimelineView(
    context: Context,
    private val onSelect: (Int) -> Unit,
    private val onAdd: () -> Unit,
    private val onDuplicate: () -> Unit,
    private val onDelete: () -> Unit,
    private val onPlay: () -> Unit,
    private val onFps: () -> Unit,
    private val onExport: () -> Unit
) : LinearLayout(context) {
    private val controls = LinearLayout(context)
    private val frames = LinearLayout(context)
    private val scroll = HorizontalScrollView(context)
    private var frameCount = 1
    private var current = 0
    private var fps = 12
    private var playing = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(5), dp(4), dp(5), dp(4))
        background = rounded(Color.parseColor("#EE17191F"), dp(18).toFloat())
        elevation = dp(9).toFloat()
        controls.orientation = HORIZONTAL
        controls.gravity = Gravity.CENTER_VERTICAL
        addView(controls, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        scroll.isHorizontalScrollBarEnabled = false
        scroll.addView(frames, HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val frameParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        frameParams.leftMargin = dp(4)
        addView(scroll, frameParams)
    }

    fun update(count: Int, selected: Int, rate: Int, isPlaying: Boolean) {
        frameCount = count.coerceAtLeast(1)
        current = selected.coerceIn(0, frameCount - 1)
        fps = rate.coerceIn(1, 60)
        playing = isPlaying
        buildControls()
        buildFrames()
    }

    private fun buildControls() {
        controls.removeAllViews()
        addControl(if (playing) "Ⅱ" else "▶", "Reproduzir/Pausar", onPlay)
        addControl("＋", "Novo frame", onAdd)
        addControl("⧉", "Duplicar frame", onDuplicate)
        addControl("−", "Remover frame", onDelete)
        addControl("${fps} fps", "Frames por segundo", onFps)
        addControl("PNG", "Exportar sequência PNG", onExport)
    }

    private fun buildFrames() {
        frames.removeAllViews()
        for (i in 0 until frameCount) {
            val item = TextView(context)
            item.text = if (i == current) "● ${i + 1}" else "${i + 1}"
            item.gravity = Gravity.CENTER
            item.textSize = 12f
            item.setTextColor(if (i == current) Color.WHITE else Color.parseColor("#D4D6DC"))
            item.background = rounded(
                if (i == current) Color.parseColor("#3868B8") else Color.parseColor("#30333B"),
                dp(12).toFloat()
            )
            item.setPadding(dp(10), 0, dp(10), 0)
            val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
            p.leftMargin = dp(3)
            p.topMargin = dp(2)
            p.rightMargin = dp(3)
            p.bottomMargin = dp(2)
            frames.addView(item, p)
            item.setOnClickListener { onSelect(i) }
        }
    }

    private fun addControl(text: String, description: String, action: () -> Unit) {
        val item = TextView(context)
        item.text = text
        item.contentDescription = description
        item.gravity = Gravity.CENTER
        item.textSize = 12f
        item.setTextColor(Color.WHITE)
        item.background = rounded(Color.parseColor("#30333B"), dp(10).toFloat())
        item.setPadding(dp(9), 0, dp(9), 0)
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        p.leftMargin = dp(2)
        p.topMargin = dp(2)
        p.rightMargin = dp(2)
        p.bottomMargin = dp(2)
        controls.addView(item, p)
        item.setOnClickListener { action() }
    }

    private fun rounded(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = radius }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
