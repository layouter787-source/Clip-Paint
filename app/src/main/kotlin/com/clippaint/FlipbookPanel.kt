package com.clippaint

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.text.InputType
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
 * Frame-by-frame workspace based on the documented Flipbook workflow.
 * This is an original Android UI; all drawing and cel data remains native.
 */
class FlipbookPanel(
    context: Context,
    private val onChanged: () -> Unit,
    private val onFinish: () -> Unit,
    private val onMiniMode: (Boolean) -> Unit,
    private val onDrag: (Float, Float) -> Unit
) : LinearLayout(context) {
    private val header = LinearLayout(context)
    private val controls = LinearLayout(context)
    private val tracksHost = LinearLayout(context)
    private val trackScrolls = ArrayList<HorizontalScrollView>()
    private var lastState = IntArray(0)
    private var mini = false
    private var currentTrack = -1
    private var currentFrames = -1
    private var currentCount = -1
    private var lastTrackCount = -1
    private var syncing = false
    private var zoomDp = 31f

    private fun chip(text: String, hint: String, action: () -> Unit): TextView =
        label(context, text, 12f, T.TEXT, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(11f), dp(8f), dp(11f), dp(8f))
            background = roundBg(T.SURFACE2, dp(12f).toFloat())
            contentDescription = hint
            tooltipText = hint
            setOnClickListener { action(); refresh(true); onChanged() }
        }

    private fun syncStrip(source: HorizontalScrollView, x: Int) {
        if (syncing) return
        syncing = true
        trackScrolls.forEach { if (it !== source && it.scrollX != x) it.scrollTo(x, 0) }
        syncing = false
    }

    private fun strip(content: View): HorizontalScrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(content, FrameLayout.LayoutParams(WRAP, WRAP))
        setOnScrollChangeListener { view, x, _, _, _ -> syncStrip(view as HorizontalScrollView, x) }
        trackScrolls.add(this)
    }

    private fun updatePreview(layerIndex: Int, frame: Int, target: ImageView) {
        val size = 48
        val pixels = Native.animationFrameThumbnail(layerIndex, frame, size, size)
        if (pixels == null || pixels.size != size * size) {
            target.setImageDrawable(null)
            return
        }
        target.setImageBitmap(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888))
    }

    private fun showExposureDialog(anchor: View, layer: Int, frame: Int) {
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
                Native.animationSetExposure(layer, frame, duration)
                refresh(true)
                onChanged()
            }
            .show()
    }

    private fun frameMenu(anchor: View, frame: Int, layer: Int) {
        val menu = PopupMenu(context, anchor)
        menu.menu.add("Duração do desenho…")
        menu.menu.add("Dividir exposição aqui")
        menu.menu.add("Preencher até ao próximo desenho")
        menu.menu.add("Duplicar frame")
        menu.menu.add("Inserir frame vazio depois")
        menu.menu.add("Eliminar frame")
        menu.menu.add("Limpar desenho desta faixa")
        menu.setOnMenuItemClickListener { item ->
            Native.animationSeek(frame)
            when (item.title.toString()) {
                "Duração do desenho…" -> showExposureDialog(anchor, layer, frame)
                "Dividir exposição aqui" -> Native.animationSplitExposure(layer, frame)
                "Preencher até ao próximo desenho" -> Native.animationFillExposure(layer, frame)
                "Duplicar frame" -> Native.animationInsertFrame(true)
                "Inserir frame vazio depois" -> Native.animationInsertFrame(false)
                "Eliminar frame" -> Native.animationRemoveFrame()
                "Limpar desenho desta faixa" -> {
                    Native.layerOp(7, layer, 0f)
                    Native.layerOp(6, layer, 0f)
                }
            }
            refresh(true)
            onChanged()
            true
        }
        menu.show()
    }

    private fun trackMenu(anchor: View, index: Int) {
        Native.layerOp(7, index, 0f)
        val menu = PopupMenu(context, anchor)
        menu.menu.add("Duplicar faixa")
        menu.menu.add("Mover para cima")
        menu.menu.add("Mover para baixo")
        menu.menu.add("Eliminar faixa")
        menu.setOnMenuItemClickListener { item ->
            when (item.title.toString()) {
                "Duplicar faixa" -> Native.layerOp(1, index, 0f)
                "Mover para cima" -> Native.layerOp(4, index, 0f)
                "Mover para baixo" -> Native.layerOp(5, index, 0f)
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
        background = roundBg(T.BAR, dp(20f).toFloat())
        elevation = dp(12f).toFloat()
        setPadding(dp(9f), dp(5f), dp(9f), dp(8f))

        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val handle = label(context, "━━━", 13f, T.DIM, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Arrastar mini Flipbook"
            setOnTouchListener(object : View.OnTouchListener {
                private var lastX = 0f
                private var lastY = 0f
                override fun onTouch(view: View, event: android.view.MotionEvent): Boolean {
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> {
                            lastX = event.rawX
                            lastY = event.rawY
                            return true
                        }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            val dx = event.rawX - lastX
                            val dy = event.rawY - lastY
                            lastX = event.rawX
                            lastY = event.rawY
                            if (mini) onDrag(dx, dy)
                            return true
                        }
                        android.view.MotionEvent.ACTION_UP,
                        android.view.MotionEvent.ACTION_CANCEL -> return true
                    }
                    return false
                }
            })
        }
        header.addView(handle, lp(dp(42f), dp(30f)))
        header.addView(label(context, "Flipbook", 14f, T.TEXT, true).apply {
            gravity = Gravity.CENTER_VERTICAL
        }, lp(0, dp(30f)).apply { weight = 1f })
        header.addView(chip("Mini", "Alternar mini Flipbook") {
            mini = !mini
            onMiniMode(mini)
            rebuildTracks()
        }, lp(WRAP, dp(30f)).apply { setMargins(dp(3f), 0, dp(3f), 0) })
        header.addView(chip("Concluir", "Voltar à Timeline") { onFinish() }, lp(WRAP, dp(30f)))
        addView(header, lp(MATCH, dp(34f)))

        controls.orientation = HORIZONTAL
        controls.gravity = Gravity.CENTER_VERTICAL
        controls.addView(chip("‹", "Frame anterior") {
            val s = Native.animationState()
            Native.animationSeek((s.getOrNull(1) ?: 0) - 1)
        }, lp(WRAP, dp(34f)))
        controls.addView(chip("▶", "Reproduzir ou pausar") {
            val s = Native.animationState()
            Native.animationSetPlaying(s.getOrNull(3) != 1)
        }, lp(WRAP, dp(34f)).apply { setMargins(dp(4f), 0, dp(4f), 0) })
        controls.addView(chip("›", "Próximo frame") {
            val s = Native.animationState()
            Native.animationSeek((s.getOrNull(1) ?: 0) + 1)
        }, lp(WRAP, dp(34f)))
        controls.addView(chip("+ Frame", "Adicionar frame") { Native.animationInsertFrame(false) },
            lp(WRAP, dp(34f)).apply { setMargins(dp(4f), 0, 0, 0) })
        controls.addView(chip("+ Faixa", "Adicionar faixa de desenho") { Native.layerOp(0, 0, 0f) },
            lp(WRAP, dp(34f)).apply { setMargins(dp(4f), 0, 0, 0) })
        controls.addView(chip("−", "Diminuir zoom dos frames") { zoomDp = (zoomDp - 3f).coerceAtLeast(16f) },
            lp(WRAP, dp(34f)).apply { setMargins(dp(4f), 0, 0, 0) })
        controls.addView(chip("+", "Aumentar zoom dos frames") { zoomDp = (zoomDp + 3f).coerceAtMost(56f) },
            lp(WRAP, dp(34f)).apply { setMargins(dp(4f), 0, 0, 0) })
        val controlsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(controls, FrameLayout.LayoutParams(WRAP, WRAP))
        }
        addView(controlsScroll, lp(MATCH, dp(40f)))

        val vertical = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        tracksHost.orientation = VERTICAL
        vertical.addView(tracksHost, FrameLayout.LayoutParams(MATCH, WRAP))
        addView(vertical, lp(MATCH, 0).apply { weight = 1f })
        refresh(true)
    }

    fun refresh(force: Boolean = false) {
        val state = Native.animationState()
        if (state.size < 8) return
        val active = Native.activeLayer()
        val frames = state[2]
        val trackCount = Native.layerCount()
        val changed = force || active != currentTrack || frames != currentCount ||
            trackCount != lastTrackCount
        lastState = state
        currentTrack = active
        currentFrames = state[1]
        currentCount = frames
        lastTrackCount = trackCount
        (controls.getChildAt(1) as? TextView)?.text = if (state[3] == 1) "Ⅱ" else "▶"
        if (changed) rebuildTracks()
        else {
            // Frame selection changes are cheap: update the selected cell in place.
            val firstTrack = if (mini) currentTrack.coerceAtLeast(0) else 0
            for (i in 0 until tracksHost.childCount) {
                val row = tracksHost.getChildAt(i) as? LinearLayout ?: continue
                val layerIndex = firstTrack + i
                val preview = row.getChildAt(2) as? ImageView
                if (preview != null) updatePreview(layerIndex, currentFrames, preview)
                val scroller = row.getChildAt(3) as? HorizontalScrollView ?: continue
                (scroller.getChildAt(0) as? TimelineFrameStrip)?.setCurrentFrame(currentFrames)
            }
        }
    }

    private fun rebuildTracks() {
        tracksHost.removeAllViews()
        trackScrolls.clear()
        val count = Native.layerCount()
        val active = Native.activeLayer()
        val totalFrames = Native.animationState().getOrNull(2)?.coerceAtLeast(1) ?: 1
        val selected = Native.animationState().getOrNull(1) ?: 0
        val fps = Native.animationState().getOrNull(0) ?: 24
        val start = if (mini) active.coerceIn(0, maxOf(0, count - 1)) else 0
        val end = if (mini) minOf(count, start + 1) else count

        for (index in start until end) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (index == active) roundBg(0x2FFFFFFF, dp(8f).toFloat()) else null
            }
            val visible = (Native.layerFlags(index) and 1) != 0
            val eye = label(context, if (visible) "◉" else "○", 16f,
                if (visible) T.TEXT else T.DIM, true).apply {
                gravity = Gravity.CENTER
                setOnClickListener {
                    Native.layerOp(8, index, 0f)
                    refresh(true)
                    onChanged()
                }
                setOnLongClickListener { trackMenu(this, index); true }
            }
            row.addView(eye, lp(dp(32f), dp(48f)))
            val name = label(context, Native.layerName(index), 11f,
                if (index == active) Color.WHITE else T.DIM, true).apply {
                maxLines = 1
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { Native.layerOp(7, index, 0f); refresh(true); onChanged() }
                setOnLongClickListener { trackMenu(this, index); true }
            }
            row.addView(name, lp(dp(78f), dp(48f)))
            val preview = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = roundBg(0xFF282B32.toInt(), dp(5f).toFloat())
                setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
                contentDescription = "Pré-visualização do frame atual da faixa ${Native.layerName(index)}"
            }
            updatePreview(index, selected, preview)
            row.addView(preview, lp(dp(48f), dp(48f)).apply {
                setMargins(dp(2f), 0, dp(4f), 0)
            })
            val frames = TimelineFrameStrip(context, totalFrames, selected, fps, zoomDp,
                onSelect = { Native.animationSeek(it); onChanged(); refresh(false) },
                scrubOnSwipe = true,
                onFrameMenu = { frameMenu(row, it, index) })
            val scroller = strip(frames)
            row.addView(scroller, lp(0, dp(50f)).apply { weight = 1f })
            tracksHost.addView(row, lp(MATCH, dp(52f)))
        }
        if (count == 0) tracksHost.addView(label(context, "Adicione uma faixa de desenho.", 12f, T.DIM))
        trackScrolls.toList().forEach { scroll ->
            scroll.post {
                val stripView = scroll.getChildAt(0) as? TimelineFrameStrip
                scroll.scrollTo(stripView?.offsetForFrame(selected) ?: 0, 0)
            }
        }
    }
}
