package com.clippaint

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView

/**
 * Timeline inspired by the Procreate Dreams workflow: fixed track headers,
 * time ruler, horizontally scrollable frame strips and a separately resizable dock.
 * The native C++ engine remains the source of truth for animation state.
 */
class AnimationPanel(
    context: Context,
    private val onChanged: () -> Unit,
    private val onResize: (Int) -> Unit,
    private val onOpenFlipbook: () -> Unit
) : LinearLayout(context) {
    private val controls = LinearLayout(context)
    private val tracksHost = LinearLayout(context)
    private val frameInfo = label(context, "", 12f, T.DIM, true)
    private val timelineScrolls = ArrayList<HorizontalScrollView>()
    private var lastState = IntArray(0)
    private var zoomDp = 38f
    private var syncingScroll = false
    private var cachedTrackCount = -1
    private var cachedFrameCount = -1
    private var cachedActiveTrack = -1
    private var cachedZoomDp = -1f
    private lateinit var rulerStrip: HorizontalScrollView

    private fun actionChip(text: String, description: String, action: () -> Unit): Chip {
        return Chip(context, text, true).apply {
            contentDescription = description
            tooltipText = description
            setOnClickListener { action(); refresh(true); onChanged() }
            layoutParams = lp(WRAP, dp(34f)).apply {
                setMargins(dp(2f), 0, dp(2f), 0)
            }
        }
    }

    private fun syncScroll(source: HorizontalScrollView, x: Int) {
        if (syncingScroll) return
        syncingScroll = true
        timelineScrolls.forEach { if (it !== source && it.scrollX != x) it.scrollTo(x, 0) }
        syncingScroll = false
    }

    private fun horizontalStrip(content: View): HorizontalScrollView {
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content, FrameLayout.LayoutParams(WRAP, WRAP))
            setOnScrollChangeListener { view, x, _, _, _ ->
                syncScroll(view as HorizontalScrollView, x)
            }
            timelineScrolls.add(this)
        }
    }

    private fun updatePreview(layerIndex: Int, frame: Int, target: ImageView) {
        val size = 40
        val pixels = Native.animationFrameThumbnail(layerIndex, frame, size, size)
        if (pixels == null || pixels.size != size * size) {
            target.setImageDrawable(null)
            return
        }
        target.setImageBitmap(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888))
    }

    private fun showExposureDialog(anchor: View, trackIndex: Int, frame: Int) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("1")
            setSelection(text.length)
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        }
        AlertDialog.Builder(context)
            .setTitle("Duração do desenho")
            .setMessage("Indica quantos frames este desenho deve permanecer visível.")
            .setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Aplicar") { _, _ ->
                val duration = input.text.toString().toIntOrNull()?.coerceIn(1, 10000) ?: 1
                Native.animationSetExposure(trackIndex, frame, duration)
                refresh(true)
                onChanged()
            }
            .show()
    }

    private fun showFrameMenu(anchor: View, frame: Int, trackIndex: Int = Native.activeLayer()) {
        val menu = PopupMenu(context, anchor)
        menu.menu.add("Ir para frame ${frame + 1}")
        menu.menu.add("Duração do desenho…")
        menu.menu.add("Dividir exposição aqui")
        menu.menu.add("Preencher até ao próximo desenho")
        menu.menu.add("Inserir frame vazio depois")
        menu.menu.add("Duplicar frame")
        menu.menu.add("Apagar frame")
        menu.menu.add("Limpar desenho desta faixa")
        menu.setOnMenuItemClickListener { item ->
            when (item.title.toString()) {
                "Ir para frame ${frame + 1}" -> Native.animationSeek(frame)
                "Duração do desenho…" -> {
                    Native.animationSeek(frame)
                    showExposureDialog(anchor, trackIndex, frame)
                }
                "Dividir exposição aqui" -> {
                    Native.animationSeek(frame)
                    Native.animationSplitExposure(trackIndex, frame)
                }
                "Preencher até ao próximo desenho" -> {
                    Native.animationSeek(frame)
                    Native.animationFillExposure(trackIndex, frame)
                }
                "Inserir frame vazio depois" -> {
                    Native.animationSeek(frame)
                    Native.animationInsertFrame(false)
                }
                "Duplicar frame" -> {
                    Native.animationSeek(frame)
                    Native.animationInsertFrame(true)
                }
                "Apagar frame" -> {
                    Native.animationSeek(frame)
                    Native.animationRemoveFrame()
                }
                "Limpar desenho desta faixa" -> {
                    Native.animationSeek(frame)
                    Native.layerOp(7, trackIndex, 0f)
                    Native.layerOp(6, trackIndex, 0f)
                }
            }
            refresh(true)
            onChanged()
            true
        }
        menu.show()
    }

    private fun showTrackMenu(anchor: View, index: Int) {
        Native.layerOp(7, index, 0f)
        val menu = PopupMenu(context, anchor)
        menu.menu.add("Duplicar faixa")
        menu.menu.add("Mover faixa para cima")
        menu.menu.add("Mover faixa para baixo")
        menu.menu.add("Eliminar faixa")
        menu.setOnMenuItemClickListener { item ->
            when (item.title.toString()) {
                "Duplicar faixa" -> Native.layerOp(1, index, 0f)
                "Mover faixa para cima" -> Native.layerOp(4, index, 0f)
                "Mover faixa para baixo" -> Native.layerOp(5, index, 0f)
                "Eliminar faixa" -> Native.layerOp(2, index, 0f)
            }
            refresh(true)
            onChanged()
            true
        }
        menu.show()
    }

    init {
        orientation = VERTICAL
        background = roundBg(T.BAR, dp(22f).toFloat())
        elevation = dp(10f).toFloat()
        setPadding(dp(10f), dp(4f), dp(10f), dp(8f))

        val resizeGrip = TextView(context).apply {
            text = "━━━━━━━━"
            gravity = Gravity.CENTER
            textSize = 12f
            setTextColor(T.DIM)
            contentDescription = "Arrastar para redimensionar a timeline"
            setOnTouchListener(object : View.OnTouchListener {
                private var downY = 0f
                private var startHeight = 0
                override fun onTouch(v: View, event: android.view.MotionEvent): Boolean {
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> {
                            downY = event.rawY
                            startHeight = this@AnimationPanel.height.takeIf { it > 0 } ?: dp(360f)
                            return true
                        }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            onResize((startHeight + (downY - event.rawY).toInt()).coerceAtLeast(dp(190f)))
                            return true
                        }
                        android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> return true
                    }
                    return false
                }
            })
        }
        addView(resizeGrip, lp(MATCH, dp(22f)))

        controls.orientation = HORIZONTAL
        controls.gravity = Gravity.CENTER_VERTICAL
        controls.addView(actionChip("‹", "Frame anterior") {
            val s = Native.animationState()
            Native.animationSeek((s.getOrNull(1) ?: 0) - 1)
        })
        controls.addView(actionChip("▶", "Reproduzir ou pausar") {
            val s = Native.animationState()
            Native.animationSetPlaying(s.getOrNull(3) != 1)
        })
        controls.addView(actionChip("›", "Próximo frame") {
            val s = Native.animationState()
            Native.animationSeek((s.getOrNull(1) ?: 0) + 1)
        })
        controls.addView(actionChip("+", "Adicionar frame") { Native.animationInsertFrame(false) })
        controls.addView(actionChip("＋ Faixa", "Adicionar faixa de desenho") {
            Native.layerOp(0, 0, 0f)
        })
        controls.addView(actionChip("Flipbook", "Abrir o ambiente Flipbook") { onOpenFlipbook() })
        controls.addView(actionChip("−", "Diminuir zoom temporal") { zoomDp = (zoomDp - 4f).coerceAtLeast(18f) })
        controls.addView(actionChip("+", "Aumentar zoom temporal") { zoomDp = (zoomDp + 4f).coerceAtMost(72f) })
        val controlsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(controls, FrameLayout.LayoutParams(WRAP, WRAP))
        }
        addView(controlsScroll, lp(MATCH, WRAP))

        frameInfo.setPadding(dp(4f), dp(5f), dp(4f), dp(3f))
        addView(frameInfo, lp(MATCH, WRAP))

        val ruler = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val heading = label(context, "FAIXA", 10f, T.DIM, true)
            addView(heading, lp(dp(144f), dp(36f)))
            rulerStrip = horizontalStrip(
                TimelineFrameStrip(context, 1, -1, 24, zoomDp, ruler = true,
                    onSelect = { Native.animationSeek(it); refresh(true); onChanged() },
                    onFrameMenu = { showFrameMenu(this, it) })
            )
            addView(rulerStrip, lp(0, dp(36f)).apply { weight = 1f })
        }
        addView(ruler, lp(MATCH, dp(38f)))

        val verticalScroll = ScrollView(context).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        tracksHost.orientation = VERTICAL
        verticalScroll.addView(tracksHost, FrameLayout.LayoutParams(MATCH, WRAP))
        addView(verticalScroll, lp(MATCH, 0).apply { weight = 1f })
        refresh(true)
    }

    fun refresh(force: Boolean = false) {
        val state = Native.animationState()
        if (state.size < 8) return
        val fps = state[0].coerceAtLeast(1)
        val frame = state[1]
        val count = state[2].coerceAtLeast(1)
        val playing = state[3] == 1
        val trackCount = Native.layerCount()
        val active = Native.activeLayer()
        frameInfo.text = "FRAME ${frame + 1} / $count    •    ${fps} FPS" +
            if (playing) "    •    REPRODUZINDO" else ""
        (controls.getChildAt(1) as? TextView)?.text = if (playing) "Ⅱ" else "▶"

        val structureChanged = force || trackCount != cachedTrackCount ||
            count != cachedFrameCount || active != cachedActiveTrack || zoomDp != cachedZoomDp
        lastState = state
        if (structureChanged) {
            cachedTrackCount = trackCount
            cachedFrameCount = count
            cachedActiveTrack = active
            cachedZoomDp = zoomDp
            rebuildTracks(frame, count, fps)
        } else {
            // Playback changes only the selected frame; keep row views and scroll positions.
            for (i in 0 until tracksHost.childCount) {
                val row = tracksHost.getChildAt(i) as? LinearLayout ?: continue
                val preview = row.getChildAt(2) as? ImageView
                if (preview != null) updatePreview(i, frame, preview)
                val scroller = row.getChildAt(3) as? HorizontalScrollView ?: continue
                (scroller.getChildAt(0) as? TimelineFrameStrip)?.setCurrentFrame(frame)
            }
            (rulerStrip.getChildAt(0) as? TimelineFrameStrip)?.setCurrentFrame(frame)
        }
    }

    private fun rebuildTracks(currentFrame: Int, frameCount: Int, fps: Int) {
        tracksHost.removeAllViews()
        timelineScrolls.clear()
        rulerStrip.removeAllViews()
        rulerStrip.addView(
            TimelineFrameStrip(context, frameCount, currentFrame, fps, zoomDp, ruler = true,
                onSelect = { Native.animationSeek(it); refresh(true); onChanged() },
                onFrameMenu = { showFrameMenu(rulerStrip, it) }),
            FrameLayout.LayoutParams(WRAP, WRAP)
        )
        timelineScrolls.add(rulerStrip)

        val count = Native.layerCount()
        val active = Native.activeLayer()
        for (index in 0 until count) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (index == active) roundBg(0x332A91D5, dp(7f).toFloat()) else null
            }
            val visible = (Native.layerFlags(index) and 1) != 0
            val eye = label(context, if (visible) "◉" else "○", 15f, if (visible) T.TEXT else T.DIM, true)
            eye.gravity = Gravity.CENTER
            eye.setOnClickListener {
                Native.layerOp(8, index, 0f)
                refresh(true)
                onChanged()
            }
            row.addView(eye, lp(dp(30f), dp(38f)))

            val name = label(context, Native.layerName(index), 10f, if (index == active) T.TEXT else T.DIM, true)
            name.maxLines = 1
            name.setPadding(dp(3f), 0, dp(4f), 0)
            name.setOnClickListener { Native.layerOp(7, index, 0f); refresh(true); onChanged() }
            name.setOnLongClickListener { showTrackMenu(name, index); true }
            row.addView(name, lp(dp(72f), dp(38f)))
            val preview = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = roundBg(0xFF282B32.toInt(), dp(4f).toFloat())
                contentDescription = "Pré-visualização do frame atual"
            }
            updatePreview(index, currentFrame, preview)
            row.addView(preview, lp(dp(38f), dp(34f)))

            val strip = horizontalStrip(
                TimelineFrameStrip(context, frameCount, currentFrame, fps, zoomDp,
                    onSelect = { Native.animationSeek(it); refresh(true); onChanged() },
                    onFrameMenu = { showFrameMenu(row, it, index) })
            )
            row.addView(strip, lp(0, dp(40f)).apply { weight = 1f })
            tracksHost.addView(row, lp(MATCH, dp(42f)))
        }
        if (count == 0) {
            tracksHost.addView(label(context, "Adicione uma faixa para começar a animação.", 12f, T.DIM))
        }
        timelineScrolls.toList().forEach { scroll ->
            scroll.post {
                val strip = scroll.getChildAt(0) as? TimelineFrameStrip
                scroll.scrollTo(strip?.offsetForFrame(currentFrame) ?: 0, 0)
            }
        }
    }
}
