package com.clippaint

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Timeline visual do Clip Paint.
 *
 * Os dados de frames e playback continuam no motor C++; esta classe trata apenas
 * da apresentacao Kotlin, navegacao e gestos da interface.
 */
class AnimationPanel(
    context: Context,
    private val onChanged: () -> Unit,
    private val onResize: (Int) -> Unit
) : LinearLayout(context) {
    private val controls = LinearLayout(context)
    private val tracksHost = LinearLayout(context)
    private val frameInfo = label(context, "", 12f, T.DIM, true)
    private val timelineScrolls = ArrayList<HorizontalScrollView>()
    private var lastState = IntArray(0)
    private var cellWidthDp = 38
    private var syncingScroll = false
    private var panelHeightPx = dp(360f)
    private lateinit var rulerStrip: HorizontalScrollView

    private fun actionChip(text: String, description: String, action: () -> Unit): Chip {
        return Chip(context, text, true).apply {
            contentDescription = description
            tooltipText = description
            setOnClickListener {
                action()
                refresh(true)
                onChanged()
            }
            layoutParams = lp(WRAP, dp(34f))
        }
    }

    private fun syncScroll(source: HorizontalScrollView, x: Int) {
        if (syncingScroll) return
        syncingScroll = true
        timelineScrolls.forEach { if (it !== source && it.scrollX != x) it.scrollTo(x, 0) }
        syncingScroll = false
    }

    private fun makeStrip(content: View): HorizontalScrollView {
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content, FrameLayout.LayoutParams(WRAP, WRAP))
            setOnScrollChangeListener { view, x, _, _, _ ->
                syncScroll(view as HorizontalScrollView, x)
            }
            timelineScrolls.add(this)
        }
    }

    private fun frameCells(count: Int, currentFrame: Int, clickable: Boolean): LinearLayout {
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            for (frame in 0 until count) {
                val cell = TextView(context).apply {
                    text = if (clickable || frame % 5 == 0) (frame + 1).toString() else ""
                    gravity = Gravity.CENTER
                    textSize = 10.5f
                    setTextColor(if (frame == currentFrame) Color.WHITE else T.DIM)
                    background = roundBg(
                        if (frame == currentFrame) T.ACCENT else T.SURFACE3,
                        dp(5f).toFloat()
                    )
                    if (clickable) {
                        contentDescription = "Ir para o frame ${frame + 1}"
                        setOnClickListener {
                            Native.animationSeek(frame)
                            onChanged()
                            refresh(true)
                        }
                    }
                    layoutParams = lp(dp(cellWidthDp.toFloat()), dp(29f)).apply {
                        setMargins(dp(2f), dp(2f), dp(2f), dp(2f))
                    }
                }
                addView(cell)
            }
        }
    }

    init {
        orientation = VERTICAL
        background = roundBg(T.BAR, dp(22f).toFloat())
        elevation = dp(10f).toFloat()
        setPadding(dp(10f), dp(4f), dp(10f), dp(8f))

        // Pega de redimensionamento: arrastar para cima/baixo altera a altura do painel.
        val resizeGrip = TextView(context).apply {
            text = "━━━━━━━━"
            gravity = Gravity.CENTER
            textSize = 12f
            setTextColor(T.DIM)
            contentDescription = "Arrastar para redimensionar a timeline"
            isClickable = true
            setOnTouchListener(object : View.OnTouchListener {
                private var downY = 0f
                private var startHeight = 0
                override fun onTouch(v: View, event: MotionEvent): Boolean {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downY = event.rawY
                            startHeight = panelHeightPx
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val delta = (downY - event.rawY).toInt()
                            panelHeightPx = (startHeight + delta).coerceAtLeast(dp(200f))\n                            onResize(panelHeightPx)
                            return true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
                    }
                    return false
                }
            })
            layoutParams = lp(MATCH, dp(22f))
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
        controls.addView(actionChip("+", "Novo frame vazio") {
            Native.animationInsertFrame(false)
        })
        controls.addView(actionChip("⧉", "Duplicar frame atual") {
            Native.animationInsertFrame(true)
        })
        controls.addView(actionChip("−", "Apagar frame atual") {
            Native.animationRemoveFrame()
        })
        controls.addView(actionChip("−", "Diminuir zoom da timeline") {
            cellWidthDp = (cellWidthDp - 4).coerceAtLeast(22)
            refresh(true)
        })
        controls.addView(actionChip("+", "Aumentar zoom da timeline") {
            cellWidthDp = (cellWidthDp + 4).coerceAtMost(76)
            refresh(true)
        })
        controls.addView(actionChip("FPS−", "Diminuir velocidade") {
            val fps = Native.animationState().getOrNull(0) ?: 24
            Native.animationSetFps((fps - 1).coerceAtLeast(1))
        })
        controls.addView(actionChip("FPS+", "Aumentar velocidade") {
            val fps = Native.animationState().getOrNull(0) ?: 24
            Native.animationSetFps((fps + 1).coerceAtMost(120))
        })
        val controlsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(controls, FrameLayout.LayoutParams(WRAP, WRAP))
        }
        addView(controlsScroll, lp(MATCH, WRAP))

        frameInfo.setPadding(dp(4f), dp(6f), dp(4f), dp(4f))
        addView(frameInfo, lp(MATCH, WRAP))

        // Régua temporal. O cabeçalho de faixa permanece fixo; todos os strips
        // partilham o mesmo deslocamento horizontal.
        val ruler = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val title = label(context, "FRAME", 10f, T.DIM, true)
            addView(title, lp(dp(78f), dp(34f)))
            rulerStrip = makeStrip(frameCells(1, -1, false))\n            addView(rulerStrip, lp(0, dp(34f)).apply { weight = 1f })
        }
        addView(ruler, lp(MATCH, dp(36f)))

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
        if (!force && state.contentEquals(lastState)) return
        val previousFrame = lastState.getOrNull(1) ?: -1
        val previousTracks = lastState.getOrNull(4) ?: -1
        val previousCount = lastState.getOrNull(2) ?: -1
        val previousFps = lastState.getOrNull(0) ?: -1
        lastState = state

        val fps = state[0]
        val frame = state[1]
        val count = state[2].coerceAtLeast(1)
        val playing = state[3] == 1
        frameInfo.text = "Frame ${frame + 1} / $count    •    ${fps} FPS" +
            if (playing) "    •    Reproduzindo" else ""
        (controls.getChildAt(1) as? TextView)?.text = if (playing) "Ⅱ" else "▶"

        if (force || previousFrame != frame || previousTracks != state[4] ||
            previousCount != count || previousFps != fps) {
            rebuildTracks(frame, count)
        }
    }

    private fun rebuildTracks(currentFrame: Int, frameCount: Int) {
        tracksHost.removeAllViews()
        timelineScrolls.clear()
        val tracks = Native.animationTrackCount()
        for (trackIndex in 0 until tracks) {
            val line = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val name = label(context, Native.animationTrackName(trackIndex), 11f, T.TEXT, true)
            name.maxLines = 1
            name.setPadding(dp(4f), 0, dp(8f), 0)
            line.addView(name, lp(dp(78f), dp(36f)))

            val strip = makeStrip(frameCells(frameCount, currentFrame, true))
            line.addView(strip, lp(0, dp(38f)).apply { weight = 1f })
            tracksHost.addView(line, lp(MATCH, dp(40f)))
        }
        if (tracks == 0) {
            tracksHost.addView(label(context, "Crie uma camada para começar a animar.", 12f, T.DIM))
        }
        // Mostra o frame selecionado sem limitar a timeline a uma janela de 24 frames.
        val targetX = (currentFrame * dp(cellWidthDp.toFloat())).coerceAtLeast(0)
        timelineScrolls.toList().forEach { it.post { it.scrollTo(targetX, 0) } }
    }
}
