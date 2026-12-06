package com.clippaint

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.graphics.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.*

private enum class StudioMode(val title: String) { COMPOSE("Compor"), PERFORM("Executar"), KEYFRAME("Quadro-chave") }
private enum class StudioTool { DRAW, SMUDGE, ERASE, SELECT }
private enum class ClipKind { DRAWING, FLIPBOOK, TEXT }
private enum class StudioDockEdge { FREE, LEFT, RIGHT, TOP, BOTTOM }
private data class StudioPoint(val x: Float, val y: Float)
private data class StudioStroke(val color: Int, val width: Float, val points: MutableList<StudioPoint> = mutableListOf())
private data class StudioKey(val frame: Int, val x: Float, val y: Float, val scale: Float, val rotation: Float, val opacity: Float)
private data class StudioPose(val x: Float, val y: Float, val scale: Float, val rotation: Float, val opacity: Float)
private data class StudioClip(
    val id: Long, var name: String, var kind: ClipKind, var start: Int = 0, var duration: Int = 24,
    var text: String = "", var baseX: Float = 0f, var baseY: Float = 0f,
    var baseScale: Float = 1f, var baseRotation: Float = 0f, var baseOpacity: Float = 1f,
    val frames: MutableMap<Int, MutableList<StudioStroke>> = mutableMapOf(),
    val keys: MutableList<StudioKey> = mutableListOf()
) {
    private val evaluatedPoseBuffer = FloatArray(5)
    fun setKey(key: StudioKey) {
        keys.removeAll { it.frame == key.frame }
        keys.add(key)
        keys.sortBy { it.frame }
        Native.animationSetKeyframe(id, key.frame, key.x, key.y, key.scale, key.rotation, key.opacity)
    }

    fun syncNativeBasePose() {
        Native.animationSetBasePose(id, baseX, baseY, baseScale, baseRotation, baseOpacity)
    }

    fun syncNativeState() {
        val frames = IntArray(keys.size)
        val packedPoses = FloatArray(keys.size * 5)
        keys.forEachIndexed { index, key ->
            frames[index] = key.frame
            val offset = index * 5
            packedPoses[offset] = key.x
            packedPoses[offset + 1] = key.y
            packedPoses[offset + 2] = key.scale
            packedPoses[offset + 3] = key.rotation
            packedPoses[offset + 4] = key.opacity
        }
        Native.animationReplaceClip(id, baseX, baseY, baseScale, baseRotation,
            baseOpacity, frames, packedPoses)
    }

    fun poseAt(frame: Int): StudioPose {
        val ok = Native.animationEvaluatePose(id, frame, evaluatedPoseBuffer)
        return if (ok) {
            StudioPose(evaluatedPoseBuffer[0], evaluatedPoseBuffer[1], evaluatedPoseBuffer[2], evaluatedPoseBuffer[3], evaluatedPoseBuffer[4])
        } else {
            StudioPose(baseX, baseY, baseScale, baseRotation, baseOpacity)
        }
    }
}
private data class StudioTrack(val id: Long, var name: String, var visible: Boolean = true, var locked: Boolean = false, val clips: MutableList<StudioClip> = mutableListOf())
private class StudioDocument {
    val tracks = mutableListOf(StudioTrack(1L, "Desenho 1"))
    var currentFrame = 0
    var fps = 12
    var duration = 1
    var selectedTrack = 0
    var selectedClipId = -1L
    var onion = true
    var onionPreviousCount = 1
    var onionNextCount = 1
    var onionOpacity = 0.32f
    var onionPreviousColor = Color.rgb(245, 78, 88)
    var onionNextColor = Color.rgb(70, 175, 255)
    var nextId = 2L
    val selectedIds = mutableSetOf<Long>()
    val selectedClip: StudioClip? get() = tracks.flatMap { it.clips }.firstOrNull { it.id == selectedClipId }
    val activeTrack: StudioTrack get() = tracks.getOrNull(selectedTrack) ?: tracks.first()
    fun addTrack() { tracks.add(0, StudioTrack(nextId++, "Faixa ${tracks.size + 1}")); selectedTrack = 0; selectedClipId = -1L }
    fun addClip(kind: ClipKind) {
        // A new clip begins with one exposure only; the user adds frames explicitly.
        val clip = StudioClip(
            nextId++,
            when (kind) { ClipKind.FLIPBOOK -> "Flipbook"; ClipKind.DRAWING -> "Desenho"; ClipKind.TEXT -> "Texto" },
            kind, currentFrame, 1
        )
        clip.syncNativeState()
        activeTrack.clips.add(clip)
        selectedClipId = clip.id
        duration = max(duration, currentFrame + 1)
    }
    fun localFrame(clip: StudioClip) = (currentFrame - clip.start).coerceIn(0, max(0, clip.duration - 1))
}

class DreamsStudioActivity : Activity() {
    private val doc = StudioDocument()
    private lateinit var drawingCanvas: CanvasView
    private lateinit var stage: FrameLayout
    private lateinit var miniFlipbookPanel: LinearLayout
    private lateinit var miniFlipbookBody: LinearLayout
    private val miniFlipbookImages = ArrayList<ImageView>()
    private val miniFlipbookFrameLabels = ArrayList<TextView>()
    private lateinit var onionOverlay: OnionSkinOverlayView
    private lateinit var frameSequence: AnimationFrameSequence
    private var timelineDockEdge = StudioDockEdge.BOTTOM
    private var miniFlipbookDockEdge = StudioDockEdge.RIGHT
    private var timelineFreeX = 0
    private var timelineFreeY = 0
    private var miniFreeX = 0
    private var miniFreeY = 0
    private var miniFlipbookVisible = false
    private var miniScrubLocked = false
    private var miniLockedFrame = 0
    private lateinit var miniLockButton: ImageButton
    private lateinit var sourceProject: Project
    private var nativeFrame = -1
    private var nativeFrameClipId = -1L
    private var nativeFrameLocalFrame = -1
    private var loadedNativeClipId = -1L
    private var forceFrameReload = false
    private val frameThumbnails = LinkedHashMap<String, Bitmap>()
    private var nativeFrameRevision = -1L
    private var loadedNativeFramePath: String? = null
    private var livePreviewBitmap: Bitmap? = null
    private var livePreviewFrame = -1
    private var livePreviewRevision = -1L
    private var livePreviewClipId = -1L
    private var livePreviewSourcePath: String? = null
    private var onionFrameMaskBitmap: Bitmap? = null
    private var onionFrameMask = -1
    private var onionFrameMaskRevision = -1L
    private var onionFrameMaskClipId = -1L
    private var onionFrameMaskSourcePath: String? = null
    private var timelineLayoutDuration = -1
    private var timelineLayoutTrackCount = -1
    private lateinit var timeline: StudioTimeline
    private lateinit var timelineScroll: HorizontalScrollView
    private lateinit var timelineVerticalScroll: ScrollView
    private lateinit var timelinePanel: LinearLayout
    private lateinit var timelineHead: LinearLayout
    private var timelinePanelHeightDp = 112
    private lateinit var status: TextView
    private lateinit var playbackButton: ImageButton
    private lateinit var onionButton: ImageButton
    private val modeButtons = mutableMapOf<StudioMode, TextView>()
    private var mode = StudioMode.COMPOSE
    private var tool = StudioTool.DRAW
    private var playing = false
    private var brushColor = Color.BLACK
    private var brushSize = 4f
    private var paintBrushIndex = -1
    private var smudgeBrushIndex = -1
    private val toolButtons = mutableMapOf<StudioTool, ImageButton>()
    private lateinit var meshButton: ImageButton
    private lateinit var colorChip: TextView
    private var meshModel = MeshModel()
    private lateinit var meshOverlay: MeshOverlayView
    private var meshTargetKey = ""
    private var meshVisible = false

    // Estado transitório de gestos de pose. A pose só entra no histórico quando o gesto termina.
    private var poseGestureActive = false
    private var poseGestureChanged = false
    private var poseGestureMulti = false
    private var poseGestureClipId = -1L
    private var poseGestureFrame = 0
    private var poseGestureStartPose: StudioPose? = null
    private var poseGestureOriginalPose: StudioPose? = null
    private var poseGestureCurrentPose: StudioPose? = null
    private var poseGestureAnchorX = 0f
    private var poseGestureAnchorY = 0f
    private var poseGestureStartSpan = 1f
    private var poseGestureStartAngle = 0f

    private val handler = Handler(Looper.getMainLooper())
    private var playbackTickNanos = 0L
    private val playback = object : Runnable {
        override fun run() {
            if (!playing) return
            val now = System.nanoTime()
            val elapsed = if (playbackTickNanos == 0L) 0L else (now - playbackTickNanos).coerceAtLeast(0L)
            playbackTickNanos = now
            val nextFrame = Native.timelineAdvance(doc.duration, doc.fps, elapsed)
            // Handler callbacks may arrive faster than the selected FPS. Do
            // not refresh the whole Studio UI until the integer frame changes.
            if (nextFrame != doc.currentFrame) {
                doc.currentFrame = nextFrame
                refresh()
            }
            val framePeriodNanos = 1_000_000_000L / doc.fps.coerceIn(1, 60)
            val workNanos = (System.nanoTime() - now).coerceAtLeast(0L)
            val remainingNanos = (framePeriodNanos - workNanos).coerceAtLeast(0L)
            val delayMillis = (remainingNanos + 999_999L) / 1_000_000L
            handler.postDelayed(this, delayMillis)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        timelineDockEdge = runCatching {
            StudioDockEdge.valueOf(savedInstanceState?.getString("timelineDockEdge") ?: "BOTTOM")
        }.getOrDefault(StudioDockEdge.BOTTOM)
        timelineFreeX = savedInstanceState?.getInt("timelineFreeX") ?: 0
        timelineFreeY = savedInstanceState?.getInt("timelineFreeY") ?: 0
        val projectId = intent.getStringExtra("id")
        sourceProject = projectId?.let { ProjectStore.load(this, it) } ?: run { finish(); return }
        frameSequence = AnimationFrameSequence(sourceProject.dir(this), sourceProject.cpd(this))
        EditorActivity.ensureNative(this)
        paintBrushIndex = Native.currentBrush(false)
        if (paintBrushIndex < 0 || (Native.brushFlags(paintBrushIndex) and 3) != 0) {
            paintBrushIndex = findPaintBrushIndex()
            if (paintBrushIndex >= 0) Native.selectBrush(false, paintBrushIndex)
        }
        smudgeBrushIndex = findSmudgeBrushIndex()
        // One finger paints or smudges. Two fingers are reserved for canvas pan/zoom/rotation.
        Native.setFlag(2, true)
        Native.animationClearAll()
        load()
        // New projects start with exactly one drawing frame. Further frames
        // are created only by the user's Add action.
        if (doc.tracks.none { it.clips.isNotEmpty() }) {
            doc.duration = 1
            doc.currentFrame = 0
            doc.addClip(ClipKind.FLIPBOOK)
            doc.selectedClip?.duration = 1
            doc.selectedClip?.let { frameSequence.initializeLegacy(it.id, 1) }
        }
        indexNativeFrameFiles()
        loadFrameThumbnails()
        buildUi()
    }

    private fun buildUi() {
        window.statusBarColor = Color.rgb(18, 19, 20)
        window.navigationBarColor = Color.rgb(18, 19, 20)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LOW_PROFILE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(18, 19, 20))
            clipChildren = false
        }

        // Compact top bar: actions are icons, not oversized text buttons.
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(3), dp(8), dp(3))
            setBackgroundColor(Color.rgb(25, 26, 27))
        }
        top.addView(iconBtn(R.drawable.ic_gms_arrow_back, "Voltar") { finish() }, lp(40, 40))
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7), 0, 0, 0)
        }
        titleBox.addView(label("CLIP PAINT", 11f, Color.WHITE, true))
        titleBox.addView(label("STUDIO", 8f, Color.rgb(145, 148, 150), true))
        top.addView(titleBox, LinearLayout.LayoutParams(0, dp(40), 1f))
        top.addView(iconBtn(R.drawable.ic_gms_undo, "Desfazer") { undoAll() }, lp(38, 40))
        top.addView(iconBtn(R.drawable.ic_gms_redo, "Refazer") { redoAll() }, lp(38, 40))
        top.addView(iconBtn(R.drawable.ic_gms_save, "Guardar projeto") {
            if (save()) toast("Projeto guardado")
        }, lp(40, 40))
        root.addView(top, LinearLayout.LayoutParams(-1, dp(46)))

        // The drawing surface owns the whole stage. Floating tools do not consume canvas space.
        stage = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(30, 31, 32))
            clipChildren = false
        }
        drawingCanvas = CanvasView(this).apply {
            onTouchStart = { if (playing) togglePlayback() }
            onTouchUpdate = { event ->
                // The canvas transform changes on multitouch navigation, not on every paint sample.
                if (event.pointerCount >= 2 && ::onionOverlay.isInitialized) onionOverlay.invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    if (::miniFlipbookPanel.isInitialized && miniFlipbookVisible) refreshMiniFlipbook()
                    if (::onionOverlay.isInitialized) refreshOnionSkin()
                    if (::timeline.isInitialized) timeline.invalidate()
                }
            }
            animationTouchInterceptor = { event -> handlePoseGesture(event) }
            setBackgroundColor(Color.TRANSPARENT)
        }
        stage.addView(drawingCanvas, FrameLayout.LayoutParams(-1, -1))
        onionOverlay = OnionSkinOverlayView(this)
        stage.addView(onionOverlay, FrameLayout.LayoutParams(-1, -1))
        meshOverlay = MeshOverlayView(this, meshModel, { applyMeshDeformation() }, { saveMesh() })
        stage.addView(meshOverlay, FrameLayout.LayoutParams(-1, -1))

        // Draw & Paint: only the four requested tools. ColorDrop is the draggable active-color chip.
        val toolbarScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(Color.rgb(25, 26, 27))
        }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        fun addTool(icon: Int, desc: String, active: Boolean, action: () -> Unit, onLongPress: (() -> Unit)? = null): ImageButton {
            val button = iconBtn(icon, desc, 38, 38, action)
            button.background = ripple(
                bg(if (active) Color.rgb(70, 73, 76) else Color.TRANSPARENT, 12),
                0x22FFFFFF
            )
            if (onLongPress != null) button.setOnLongClickListener {
                onLongPress()
                true
            }
            toolbar.addView(button, lp(38, 38))
            return button
        }

        toolButtons[StudioTool.DRAW] = addTool(R.drawable.ic_gms_draw, "Pincel", tool == StudioTool.DRAW,
            { selectStudioTool(StudioTool.DRAW) },
            { showBrushPicker(StudioTool.DRAW) })
        toolButtons[StudioTool.SMUDGE] = addTool(R.drawable.ic_gms_blur_on, "Misturar (Smudge)", tool == StudioTool.SMUDGE,
            { selectStudioTool(StudioTool.SMUDGE) },
            { showBrushPicker(StudioTool.SMUDGE) })
        toolButtons[StudioTool.ERASE] = addTool(R.drawable.ic_gms_ink_eraser, "Borracha", tool == StudioTool.ERASE,
            { selectStudioTool(StudioTool.ERASE) },
            { showBrushPicker(StudioTool.ERASE) })
        meshButton = addTool(R.drawable.ic_gms_grid_view, "Malha", meshVisible, { showMeshMenu() })

        val colorDropPreview = View(this).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            elevation = dp(20).toFloat()
        }
        colorChip = TextView(this).apply {
            text = "●"
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(brushColor)
            contentDescription = "ColorDrop. Toca para escolher a cor; arrasta a amostra até uma área fechada para a preencher."
            tooltipText = "ColorDrop — arrasta a cor para a área que queres pintar"
            background = ripple(bg(Color.TRANSPARENT, 18), 0x22FFFFFF)
            isClickable = true
            setOnTouchListener(object : View.OnTouchListener {
                private var downX = 0f
                private var downY = 0f
                private var dragged = false
                override fun onTouch(view: View, event: MotionEvent): Boolean {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = event.rawX
                            downY = event.rawY
                            dragged = false
                            view.parent?.requestDisallowInterceptTouchEvent(true)
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = event.rawX - downX
                            val dy = event.rawY - downY
                            if (!dragged && sqrt(dx * dx + dy * dy) > dp(8)) dragged = true
                            if (dragged) {
                                val location = IntArray(2)
                                stage.getLocationOnScreen(location)
                                val x = (event.rawX - location[0]).roundToInt()
                                val y = (event.rawY - location[1]).roundToInt()
                                val preview = colorDropPreview.background as? android.graphics.drawable.GradientDrawable
                                preview?.setColor(brushColor)
                                val params = (colorDropPreview.layoutParams as? FrameLayout.LayoutParams)
                                    ?: FrameLayout.LayoutParams(dp(30), dp(30))
                                params.leftMargin = (x - dp(15)).coerceIn(0, max(0, stage.width - dp(30)))
                                params.topMargin = (y - dp(15)).coerceIn(0, max(0, stage.height - dp(30)))
                                colorDropPreview.layoutParams = params
                                colorDropPreview.visibility = View.VISIBLE
                            }
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            colorDropPreview.visibility = View.GONE
                            if (dragged) {
                                val location = IntArray(2)
                                stage.getLocationOnScreen(location)
                                val x = (event.rawX - location[0]).roundToInt()
                                val y = (event.rawY - location[1]).roundToInt()
                                val point = Rect(0, 0, stage.width, stage.height)
                                val timelineRect = Rect()
                                val toolbarRect = Rect()
                                timelinePanel.getHitRect(timelineRect)
                                toolbarScroll.getHitRect(toolbarRect)
                                val overUi = timelineRect.contains(x, y) || toolbarRect.contains(x, y)
                                val filled = point.contains(x, y) && !overUi &&
                                    runCatching { Native.colorDrop(x.toFloat(), y.toFloat()) }.getOrDefault(false)
                                if (filled) {
                                    livePreviewRevision = -1L
                                    onionFrameMaskRevision = -1L
                                    refresh()
                                } else {
                                    toast("Não foi possível pintar aqui. Arrasta a amostra para dentro de uma área fechada do desenho.")
                                }
                            } else {
                                showColorPalette()
                            }
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                            return true
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            dragged = false
                            colorDropPreview.visibility = View.GONE
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                            return true
                        }
                    }
                    return true
                }
            })
        }
        toolbar.addView(colorChip, lp(40, 38))
        toolbarScroll.addView(toolbar)
        toolbarScroll.background = bg(Color.rgb(25, 26, 27), 12)

        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        stage.addView(toolbarScroll, FrameLayout.LayoutParams(WRAP, dp(44), Gravity.TOP or Gravity.RIGHT).apply {
            topMargin = dp(8)
            rightMargin = dp(8)
        })
        colorDropPreview.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(brushColor)
            setStroke(dp(3), Color.WHITE)
        }
        stage.addView(colorDropPreview, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.LEFT))

        // Mobile timeline: fixed to the bottom edge, full width, never floats
        // over the canvas and never docks vertically at the side of the screen.
        timelinePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(Color.rgb(22, 23, 24), 10)
            elevation = dp(14).toFloat()
            clipChildren = false
            setPadding(dp(6), dp(3), dp(6), dp(4))
        }

        timelineHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), 0)
        }
        val timelineMetaRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        val timelineDragHandle = TextView(this).apply {
            text = "⠿"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(190, 193, 195))
            contentDescription = "Arrastar a timeline. Solta junto a uma borda para encaixar."
            background = ripple(bg(Color.TRANSPARENT, 8), 0x33FFFFFF)
        }
        timelineMetaRow.addView(timelineDragHandle, lp(28, 32))
        status = label("", 9f, Color.rgb(205, 208, 210), true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(5), 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        timelineMetaRow.addView(status, LinearLayout.LayoutParams(0, dp(32), 1f))

        val timelineActions = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        timelineActions.addView(iconBtn(R.drawable.ic_gms_skip_previous, "Quadro anterior", 32, 32) {
            doc.currentFrame = (doc.currentFrame - 1).coerceAtLeast(0)
            refresh()
        }, lp(32, 32))
        playbackButton = iconBtn(
            if (playing) R.drawable.ic_gms_pause else R.drawable.ic_gms_play_arrow,
            "Reproduzir", 34, 32
        ) { togglePlayback() }
        timelineActions.addView(playbackButton, lp(34, 32))
        timelineActions.addView(iconBtn(R.drawable.ic_gms_skip_next, "Próximo quadro", 32, 32) {
            doc.currentFrame = (doc.currentFrame + 1).coerceAtMost(doc.duration - 1)
            refresh()
        }, lp(32, 32))
        onionButton = iconBtn(
            if (doc.onion) R.drawable.ic_gms_visibility else R.drawable.ic_gms_visibility_off,
            if (doc.onion) "Desativar Onion Skin" else "Ativar Onion Skin",
            32, 32
        ) {
            doc.onion = !doc.onion
            commitStudioHistory()
            refresh()
        }
        timelineActions.addView(onionButton, lp(32, 32))
        timelineActions.addView(iconBtn(R.drawable.ic_gms_add, "Adicionar quadro vazio", 32, 32) {
            addFrame()
        }, lp(32, 32))
        timelineActions.addView(iconBtn(R.drawable.ic_gms_more_vert, "Mais opções da timeline", 32, 32) {
            showTimelineMenu()
        }, lp(32, 32))
        val timelineActionsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(timelineActions, FrameLayout.LayoutParams(WRAP, MATCH))
        }
        timelineHead.addView(timelineMetaRow, LinearLayout.LayoutParams(0, dp(34), 1f))
        timelineHead.addView(timelineActionsScroll, LinearLayout.LayoutParams(dp(204), dp(34)))
        timelinePanel.addView(timelineHead, LinearLayout.LayoutParams(-1, dp(34)))
        installTimelineDragHandle(timelineDragHandle)

        timelineScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
            setBackgroundColor(Color.rgb(27, 28, 29))
        }
        timeline = StudioTimeline(this, doc, { track, clip, frame ->
            if (!saveNativeFrame()) {
                toast("Não foi possível guardar o desenho atual.")
                return@StudioTimeline
            }
            doc.selectedTrack = track
            doc.selectedClipId = clip?.id ?: -1L
            doc.currentFrame = frame.coerceIn(0, doc.duration - 1)
            clip?.let { frameSequence.ensureDuration(it.id, it.duration) }
            refresh()
        }, { clip ->
            if (doc.selectedIds.contains(clip.id)) doc.selectedIds.remove(clip.id) else doc.selectedIds.add(clip.id)
            refresh()
        }, { trackIndex, action ->
            val track = doc.tracks.getOrNull(trackIndex) ?: return@StudioTimeline
            when (action) {
                0 -> {
                    if (!saveNativeFrame()) {
                        toast("Não foi possível guardar o desenho atual.")
                        return@StudioTimeline
                    }
                    doc.selectedTrack = trackIndex
                    val clip = track.clips.lastOrNull {
                        doc.currentFrame in it.start until (it.start + it.duration)
                    }
                    doc.selectedClipId = clip?.id ?: -1L
                }
                1 -> {
                    if (!saveNativeFrame()) {
                        toast("Não foi possível guardar o desenho atual.")
                        return@StudioTimeline
                    }
                    track.visible = !track.visible
                }
                2 -> track.locked = !track.locked
            }
            commitStudioHistory()
            refresh()
        }, { clipId, localFrame -> thumbnailForFrame(clipId, localFrame) })
        timelineScroll.addView(timeline)

        timelineVerticalScroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = doc.tracks.size > 1
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
            addView(timelineScroll, FrameLayout.LayoutParams(-1, timeline.contentHeightPx()))
        }
        timelinePanel.addView(timelineVerticalScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        stage.addView(timelinePanel, FrameLayout.LayoutParams(-1, dp(timelinePanelHeightDp), Gravity.BOTTOM))
        stage.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                updateTimelinePanelLayout()
            }
        }
        stage.post {
            updateTimelinePanelLayout()
            toolbarScroll.bringToFront()
            colorDropPreview.bringToFront()
        }

        // A pré-visualização flutuante antiga foi retirada. A timeline é a
        // única área que representa os quadros do Flipbook.

        setContentView(root)

        Native.studioHistoryReset(studioSnapshot())
        refresh()
    }

    private fun updateTimelinePanelLayout() {
        if (!::stage.isInitialized || !::timelinePanel.isInitialized || stage.width <= 0 || stage.height <= 0) return
        val sw = stage.width
        val sh = stage.height
        val sideDock = timelineDockEdge == StudioDockEdge.LEFT || timelineDockEdge == StudioDockEdge.RIGHT
        val sideMax = max(dp(140), min(dp(260), sw - dp(12)))
        val sideMin = min(dp(168), sideMax)
        val sideWidth = (sw * 0.42f).roundToInt().coerceIn(sideMin, sideMax)
        val horizontalHeight = dp(timelinePanelHeightDp).coerceAtMost(
            max(dp(88), sh - dp(if (timelineDockEdge == StudioDockEdge.TOP) 60 else 12))
        )
        val params = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.LEFT)

        if (::timelineHead.isInitialized && timelineHead.childCount >= 2) {
            timelineHead.orientation = if (sideDock) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            val headParams = timelineHead.layoutParams as? LinearLayout.LayoutParams
            if (headParams != null) {
                headParams.height = dp(if (sideDock) 68 else 34)
                timelineHead.layoutParams = headParams
            }
            if (::timeline.isInitialized) {
                timeline.setCompactMode(sideDock)
                val contentHeight = timeline.contentHeightPx()
                val scrollParams = timelineScroll.layoutParams as? FrameLayout.LayoutParams
                if (scrollParams != null && scrollParams.height != contentHeight) {
                    scrollParams.height = contentHeight
                    timelineScroll.layoutParams = scrollParams
                }
            }
            val meta = timelineHead.getChildAt(0)
            val actions = timelineHead.getChildAt(1)
            meta.layoutParams = if (sideDock) {
                LinearLayout.LayoutParams(-1, dp(32))
            } else {
                LinearLayout.LayoutParams(0, dp(34), 1f)
            }
            actions.layoutParams = if (sideDock) {
                LinearLayout.LayoutParams(-1, dp(34))
            } else {
                LinearLayout.LayoutParams(dp(204), dp(34))
            }
        }

        when (timelineDockEdge) {
            StudioDockEdge.LEFT -> {
                params.width = sideWidth
                params.height = sh - dp(12)
                params.leftMargin = dp(6)
                params.topMargin = dp(6)
            }
            StudioDockEdge.RIGHT -> {
                params.width = sideWidth
                params.height = (sh - dp(58)).coerceAtLeast(dp(64))
                params.leftMargin = sw - sideWidth - dp(6)
                params.topMargin = dp(52)
            }
            StudioDockEdge.TOP -> {
                params.width = sw - dp(12)
                params.height = horizontalHeight
                params.leftMargin = dp(6)
                params.topMargin = dp(52)
            }
            StudioDockEdge.BOTTOM -> {
                params.width = sw - dp(12)
                params.height = horizontalHeight
                params.leftMargin = dp(6)
                params.topMargin = sh - horizontalHeight - dp(6)
            }
            StudioDockEdge.FREE -> {
                val freeWidth = (sw * 0.72f).roundToInt().coerceIn(min(dp(240), sw - dp(12)), max(dp(240), sw - dp(12)))
                params.width = freeWidth
                params.height = horizontalHeight
                params.leftMargin = timelineFreeX.coerceIn(0, max(0, sw - freeWidth))
                params.topMargin = timelineFreeY.coerceIn(0, max(0, sh - horizontalHeight))
            }
        }
        timelinePanel.layoutParams = params
        timelinePanel.requestLayout()
    }

    private fun installTimelineDragHandle(handle: View) {
        handle.setOnTouchListener(object : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var startLeft = 0
            private var startTop = 0
            private var moved = false
            override fun onTouch(view: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        val params = timelinePanel.layoutParams as? FrameLayout.LayoutParams
                        startLeft = params?.leftMargin ?: dp(6)
                        startTop = params?.topMargin ?: dp(6)
                        moved = false
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downX).roundToInt()
                        val dy = (event.rawY - downY).roundToInt()
                        if (!moved && abs(dx) + abs(dy) > dp(6)) moved = true
                        if (moved) {
                            timelineDockEdge = StudioDockEdge.FREE
                            timelineFreeX = startLeft + dx
                            timelineFreeY = startTop + dy
                            updateTimelinePanelLayout()
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (moved) {
                            val location = IntArray(2)
                            stage.getLocationOnScreen(location)
                            val x = (event.rawX - location[0]).roundToInt()
                            val y = (event.rawY - location[1]).roundToInt()
                            val distances = listOf(
                                Pair(StudioDockEdge.LEFT, x),
                                Pair(StudioDockEdge.RIGHT, swDistance(stage.width, x)),
                                Pair(StudioDockEdge.TOP, y),
                                Pair(StudioDockEdge.BOTTOM, swDistance(stage.height, y))
                            )
                            val nearest = distances.minByOrNull { it.second }
                            timelineDockEdge = if (nearest != null && nearest.second <= dp(44)) nearest.first else StudioDockEdge.FREE
                            timelineFreeX = startLeft + (event.rawX - downX).roundToInt()
                            timelineFreeY = startTop + (event.rawY - downY).roundToInt()
                            updateTimelinePanelLayout()
                        }
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                        updateTimelinePanelLayout()
                        return true
                    }
                }
                return true
            }
        })
    }

    private fun swDistance(size: Int, coordinate: Int): Int = abs(size - coordinate)

    private fun buildMiniFlipbookPanel() {
        miniFlipbookPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(5), dp(6), dp(6))
            background = bg(Color.rgb(25, 26, 27), 14)
            elevation = dp(10).toFloat()
            visibility = View.GONE
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val handle = TextView(this).apply {
            text = "━━"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(180, 183, 185))
            contentDescription = "Arrastar mini Flipbook para qualquer posição"
            setOnTouchListener(object : View.OnTouchListener {
                var downX = 0f
                var downY = 0f
                var startX = 0
                var startY = 0
                var moved = false
                override fun onTouch(v: View, e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = e.rawX; downY = e.rawY
                            val p = miniFlipbookPanel.layoutParams as? FrameLayout.LayoutParams
                            startX = p?.leftMargin ?: dp(8); startY = p?.topMargin ?: dp(8)
                            moved = false
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (e.rawX - downX).roundToInt()
                            val dy = (e.rawY - downY).roundToInt()
                            if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > dp(5)) moved = true
                            if (moved) {
                                miniFlipbookDockEdge = StudioDockEdge.FREE
                                miniFreeX = startX + dx; miniFreeY = startY + dy
                                updateMiniFlipbookLayout()
                            }
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (moved) {
                                val location = IntArray(2); stage.getLocationOnScreen(location)
                                val x = (e.rawX - location[0]).roundToInt()
                                val y = (e.rawY - location[1]).roundToInt()
                                val edge = dp(30)
                                miniFlipbookDockEdge = when {
                                    x < edge -> StudioDockEdge.LEFT
                                    x > stage.width - edge -> StudioDockEdge.RIGHT
                                    y < edge -> StudioDockEdge.TOP
                                    y > stage.height - edge -> StudioDockEdge.BOTTOM
                                    else -> StudioDockEdge.FREE
                                }
                                updateMiniFlipbookLayout()
                            }
                            return true
                        }
                        MotionEvent.ACTION_CANCEL -> return true
                    }
                    return false
                }
            })
        }
        head.addView(handle, LinearLayout.LayoutParams(dp(28), dp(22)))
        head.addView(label("FLIPBOOK", 8f, Color.WHITE, true),
            LinearLayout.LayoutParams(0, dp(22), 1f))
        head.addView(iconBtn(R.drawable.ic_gms_close, "Fechar mini Flipbook") {
            miniFlipbookVisible = false
            miniFlipbookPanel.visibility = View.GONE
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        miniFlipbookPanel.addView(head, LinearLayout.LayoutParams(-1, dp(24)))

        miniFlipbookBody = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        repeat(3) { index ->
            val cell = FrameLayout(this).apply {
                setBackgroundColor(if (index == 1) Color.rgb(73, 76, 79) else Color.rgb(43, 45, 47))
                isClickable = false
                isFocusable = false
            }
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(3), dp(3), dp(3), dp(3))
                contentDescription = when (index) { 0 -> "Frame anterior"; 1 -> "Frame atual"; else -> "Próximo frame" }
                isClickable = false
                isFocusable = false
            }
            cell.addView(image, FrameLayout.LayoutParams(-1, -1))
            val frameLabel = label("—", 8f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                setBackgroundColor(Color.argb(150, 20, 21, 22))
            }
            cell.addView(frameLabel, FrameLayout.LayoutParams(-1, dp(12), Gravity.BOTTOM))
            miniFlipbookImages.add(image)
            miniFlipbookFrameLabels.add(frameLabel)
            miniFlipbookBody.addView(cell, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            })
        }
        miniFlipbookBody.isClickable = true
        miniFlipbookBody.setOnTouchListener(object : View.OnTouchListener {
            var downX = 0f
            var downY = 0f
            var startFrame = 0
            var moved = false
            var downAt = 0L
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                val clip = doc.selectedClip ?: return false
                if (clip.kind != ClipKind.FLIPBOOK) return false
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.x
                        downY = e.y
                        startFrame = doc.currentFrame
                        downAt = e.eventTime
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val verticalScrub = miniFlipbookBody.orientation == LinearLayout.VERTICAL
                        val delta = if (verticalScrub) downY - e.y else downX - e.x
                        if (kotlin.math.abs(delta) > dp(8)) moved = true
                        if (moved) {
                            val step = (delta / dp(28).toFloat()).roundToInt()
                            val nextFrame = (startFrame + step).coerceIn(clip.start, clip.start + clip.duration - 1)
                            if (nextFrame != doc.currentFrame) {
                                doc.currentFrame = nextFrame
                                refresh()
                            }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved && e.eventTime - downAt > 500L) {
                            val menu = PopupMenu(this@DreamsStudioActivity, miniFlipbookBody)
                            menu.menu.add("Duplicar frame")
                            menu.menu.add("Adicionar frame")
                            menu.menu.add("Eliminar frame")
                            menu.setOnMenuItemClickListener { item ->
                                when (item.title.toString()) {
                                    "Duplicar frame" -> duplicateFrame()
                                    "Adicionar frame" -> addFrame()
                                    "Eliminar frame" -> deleteFrame()
                                }
                                refresh()
                                true
                            }
                            menu.show()
                        } else if (moved && miniScrubLocked) {
                            doc.currentFrame = miniLockedFrame.coerceIn(clip.start, clip.start + clip.duration - 1)
                            refresh()
                        } else if (!moved) {
                            val verticalTap = miniFlipbookBody.orientation == LinearLayout.VERTICAL
                            val fraction = if (verticalTap) e.y / max(1f, miniFlipbookBody.height.toFloat())
                                else e.x / max(1f, miniFlipbookBody.width.toFloat())
                            val selected = (fraction * 3f).toInt().coerceIn(0, 2)
                            doc.currentFrame = (startFrame + selected - 1).coerceIn(clip.start, clip.start + clip.duration - 1)
                            refresh()
                        }
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        })
        miniFlipbookPanel.addView(miniFlipbookBody, LinearLayout.LayoutParams(-1, 0, 1f))
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER }
        miniLockButton = iconBtn(R.drawable.ic_gms_visibility, "Bloquear frame de referência") {
            miniScrubLocked = !miniScrubLocked
            miniLockedFrame = doc.currentFrame
            miniLockButton.setImageResource(if (miniScrubLocked) R.drawable.ic_lock else R.drawable.ic_unlock)
            miniLockButton.contentDescription = if (miniScrubLocked) "Desbloquear frame de referência" else "Bloquear frame de referência"
        }
        actions.addView(miniLockButton, lp(22, 22))
        actions.addView(iconBtn(R.drawable.ic_gms_skip_previous, "Desenho anterior") {
            val clip = doc.selectedClip
            if (clip != null && clip.kind == ClipKind.FLIPBOOK)
                doc.currentFrame = (doc.currentFrame - 1).coerceAtLeast(clip.start)
            refresh()
        }, lp(22, 22))
        actions.addView(iconBtn(R.drawable.ic_gms_play_arrow, "Reproduzir ou pausar") {
            togglePlayback()
        }, lp(22, 22))
        actions.addView(iconBtn(R.drawable.ic_gms_add, "Adicionar desenho ao Flipbook") { addFrame() }, lp(22, 22))
        actions.addView(iconBtn(R.drawable.ic_gms_skip_next, "Próximo desenho") {
            val clip = doc.selectedClip
            if (clip != null && clip.kind == ClipKind.FLIPBOOK)
                doc.currentFrame = (doc.currentFrame + 1).coerceAtMost(clip.start + clip.duration - 1)
            refresh()
        }, lp(22, 22))
        val actionScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(actions, FrameLayout.LayoutParams(WRAP, MATCH))
        }
        miniFlipbookPanel.addView(actionScroll, LinearLayout.LayoutParams(-1, dp(24)))
        stage.addView(miniFlipbookPanel, FrameLayout.LayoutParams(dp(212), dp(88),
            Gravity.RIGHT or Gravity.CENTER_VERTICAL).apply {
            rightMargin = dp(8)
        })
        stage.post { updateMiniFlipbookLayout() }
    }

    private fun updateMiniFlipbookLayout() {
        if (!::stage.isInitialized || !::miniFlipbookPanel.isInitialized || stage.width <= 0 || stage.height <= 0) return
        val sw = stage.width
        val sh = stage.height
        val side = miniFlipbookDockEdge == StudioDockEdge.LEFT || miniFlipbookDockEdge == StudioDockEdge.RIGHT
        miniFlipbookBody.orientation = if (side) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        for (i in 0 until miniFlipbookBody.childCount) {
            miniFlipbookBody.getChildAt(i).layoutParams = if (side) {
                LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            } else {
                LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            }
        }
        // Three compact cells with fixed dp dimensions, not a large percentage of the screen.
        val w = min(if (side) dp(92) else dp(212), max(dp(76), sw - dp(12)))
        val h = min(if (side) dp(220) else dp(88), max(dp(72), sh - dp(12)))
        val p = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.LEFT)
        when (miniFlipbookDockEdge) {
            StudioDockEdge.LEFT -> { p.leftMargin = dp(6); p.topMargin = (sh - h) / 2 }
            StudioDockEdge.RIGHT -> { p.leftMargin = sw - w - dp(6); p.topMargin = (sh - h) / 2 }
            StudioDockEdge.TOP -> { p.leftMargin = (sw - w) / 2; p.topMargin = dp(6) }
            StudioDockEdge.BOTTOM -> { p.leftMargin = (sw - w) / 2; p.topMargin = sh - h - dp(6) }
            StudioDockEdge.FREE -> {
                p.leftMargin = miniFreeX.coerceIn(0, max(0, sw - w))
                p.topMargin = miniFreeY.coerceIn(0, max(0, sh - h))
            }
        }
        miniFlipbookPanel.layoutParams = p
    }

    private fun toggleMiniFlipbook() {
        val clip = doc.selectedClip
        if (clip == null || clip.kind != ClipKind.FLIPBOOK) {
            toast("Seleciona um Flipbook na Timeline primeiro")
            return
        }
        miniFlipbookVisible = !miniFlipbookVisible
        miniFlipbookPanel.visibility = if (miniFlipbookVisible) View.VISIBLE else View.GONE
        if (miniFlipbookVisible) {
            miniLockedFrame = doc.currentFrame
            updateMiniFlipbookLayout()
            refreshMiniFlipbook()
        }
    }

    private fun refreshMiniFlipbook() {
        val clip = doc.selectedClip
        if (clip == null || clip.kind != ClipKind.FLIPBOOK) {
            miniFlipbookImages.forEach { it.setImageDrawable(null) }
            miniFlipbookFrameLabels.forEach { it.text = "—" }
            return
        }
        val frames = intArrayOf(doc.currentFrame - 1, doc.currentFrame, doc.currentFrame + 1)
        miniFlipbookImages.forEachIndexed { index, image ->
            val frame = frames[index]
            val inClip = frame in clip.start until clip.start + clip.duration
            image.setImageBitmap(if (inClip) thumbnailForFrame(clip.id, frame - clip.start) else null)
            image.alpha = if (index == 1) 1f else 0.78f
            miniFlipbookFrameLabels.getOrNull(index)?.text = if (inClip) "${frame + 1}" else "—"
            miniFlipbookBody.getChildAt(index)?.background = bg(
                if (index == 1) Color.rgb(78, 83, 88) else Color.rgb(39, 41, 43), 5
            )
        }
    }

    private fun iconBtn(icon: Int, description: String, width: Int = 40, height: Int = 40, action: () -> Unit): ImageButton {
        return ImageButton(this).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            imageTintList = android.content.res.ColorStateList.valueOf(Color.rgb(226, 227, 228))
            background = ripple(bg(Color.TRANSPARENT, 12), 0x22FFFFFF)
            contentDescription = description
            tooltipText = description
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(dp(width), dp(height)).apply {
                setMargins(dp(1), dp(1), dp(1), dp(1))
            }
        }
    }

    private fun showTimelineMenu() {
        val choices = arrayOf(
            "Duplicar quadro atual",
            "Eliminar quadro atual",
            "Adicionar conteúdo ou faixa",
            "Modo: Compor",
            "Modo: Executar",
            "Modo: Quadro-chave",
            "FPS: ${doc.fps}",
            "Definições de Onion Skin"
        )
        AlertDialog.Builder(this).setTitle("Timeline").setItems(choices) { _, which ->
            when (which) {
                0 -> duplicateFrame()
                1 -> deleteFrame()
                2 -> showCreateMenu()
                3 -> mode = StudioMode.COMPOSE
                4 -> mode = StudioMode.PERFORM
                5 -> mode = StudioMode.KEYFRAME
                6 -> {
                    doc.fps = when (doc.fps) { 8 -> 12; 12 -> 24; 24 -> 30; else -> 8 }
                    commitStudioHistory()
                }
                7 -> showOnionSettings()
            }
            refresh()
        }.show()
    }

    private fun showOnionSettings() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }

        val previousLabel = label("Frames anteriores: ${doc.onionPreviousCount}", 12f, Color.DKGRAY)
        panel.addView(previousLabel, LinearLayout.LayoutParams(-1, dp(26)))
        val previousSeek = SeekBar(this).apply {
            max = 3
            progress = doc.onionPreviousCount.coerceIn(0, 3)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    previousLabel.text = "Frames anteriores: $progress"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        panel.addView(previousSeek, LinearLayout.LayoutParams(-1, dp(42)))

        val nextLabel = label("Frames seguintes: ${doc.onionNextCount}", 12f, Color.DKGRAY)
        panel.addView(nextLabel, LinearLayout.LayoutParams(-1, dp(26)))
        val nextSeek = SeekBar(this).apply {
            max = 3
            progress = doc.onionNextCount.coerceIn(0, 3)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    nextLabel.text = "Frames seguintes: $progress"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        panel.addView(nextSeek, LinearLayout.LayoutParams(-1, dp(42)))

        val opacityLabel = label("Opacidade: ${(doc.onionOpacity * 100).roundToInt()}%", 12f, Color.DKGRAY)
        panel.addView(opacityLabel, LinearLayout.LayoutParams(-1, dp(26)))
        val opacitySeek = SeekBar(this).apply {
            max = 80
            progress = (doc.onionOpacity * 100).roundToInt().coerceIn(0, 80)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    opacityLabel.text = "Opacidade: $progress%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        panel.addView(opacitySeek, LinearLayout.LayoutParams(-1, dp(42)))

        val palette = intArrayOf(
            Color.rgb(245, 78, 88), Color.rgb(65, 170, 255),
            Color.rgb(60, 190, 125), Color.rgb(245, 185, 65), Color.WHITE
        )
        var previousColor = doc.onionPreviousColor
        var nextColor = doc.onionNextColor
        fun colorName(color: Int): String = when (color) {
            palette[0] -> "vermelho"
            palette[1] -> "azul"
            palette[2] -> "verde"
            palette[3] -> "amarelo"
            else -> "branco"
        }
        val previousColorButton = TextView(this).apply {
            text = "Cor anterior: ${colorName(previousColor)}"
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(Color.DKGRAY)
            setOnClickListener {
                val index = palette.indexOf(previousColor).let { if (it < 0) 0 else it }
                previousColor = palette[(index + 1) % palette.size]
                text = "Cor anterior: ${colorName(previousColor)}"
            }
        }
        val nextColorButton = TextView(this).apply {
            text = "Cor seguinte: ${colorName(nextColor)}"
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(Color.DKGRAY)
            setOnClickListener {
                val index = palette.indexOf(nextColor).let { if (it < 0) 0 else it }
                nextColor = palette[(index + 1) % palette.size]
                text = "Cor seguinte: ${colorName(nextColor)}"
            }
        }
        panel.addView(previousColorButton, LinearLayout.LayoutParams(-1, dp(36)))
        panel.addView(nextColorButton, LinearLayout.LayoutParams(-1, dp(36)))

        AlertDialog.Builder(this)
            .setTitle("Onion Skin")
            .setView(panel)
            .setPositiveButton("Aplicar") { _, _ ->
                doc.onionPreviousCount = previousSeek.progress
                doc.onionNextCount = nextSeek.progress
                doc.onionOpacity = (opacitySeek.progress / 100f).coerceIn(0f, 0.8f)
                doc.onionPreviousColor = previousColor
                doc.onionNextColor = nextColor
                doc.onion = true
                commitStudioHistory()
                refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showCreateMenu() {
        val options = arrayOf("Flipbook (quadro a quadro)", "Desenho", "Texto", "Faixa")
        AlertDialog.Builder(this).setTitle("Adicionar conteúdo").setItems(options) { _, which ->
            when (which) {
                0 -> {
                    doc.addClip(ClipKind.FLIPBOOK)
                    selectStudioTool(StudioTool.DRAW)
                }
                1 -> {
                    doc.addClip(ClipKind.DRAWING)
                    selectStudioTool(StudioTool.DRAW)
                }
                2 -> addTextClip()
                3 -> doc.addTrack()
            }
            commitStudioHistory()
            refresh()
        }.show()
    }
    private fun addTextClip() {
        val input = EditText(this).apply { hint = "Escreve o texto"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        AlertDialog.Builder(this).setTitle("Novo texto").setView(input).setPositiveButton("Adicionar") { _, _ ->
            val text = input.text.toString().trim()
            if (text.isNotEmpty()) { doc.addClip(ClipKind.TEXT); doc.selectedClip?.text = text; commitStudioHistory() }
            refresh()
        }.setNegativeButton("Cancelar", null).show()
    }
    private fun removeTrack() {
        if (doc.tracks.size <= 1) { toast("O projeto precisa de pelo menos uma faixa"); return }
        val removed = doc.tracks.removeAt(doc.selectedTrack.coerceIn(0, doc.tracks.lastIndex))
        if (removed.clips.any { it.id == doc.selectedClipId }) doc.selectedClipId = -1L
        doc.selectedTrack = doc.selectedTrack.coerceAtMost(doc.tracks.lastIndex)
        commitStudioHistory()
    }
    private fun addFrame() {
        val clip = doc.selectedClip
        if (clip == null) {
            doc.addClip(ClipKind.FLIPBOOK)
            doc.selectedClip?.let { frameSequence.ensureDuration(it.id, it.duration) }
            commitStudioHistory()
            refresh()
            return
        }
        if (clip.kind != ClipKind.FLIPBOOK) { toast("Seleciona um Flipbook"); return }
        // Persist the old playhead before inserting, or its drawing would be written into the new slot.
        if (!saveNativeFrame()) { toast("Não foi possível guardar o frame atual."); return }
        val insert = doc.localFrame(clip) + 1
        val globalInsert = clip.start + insert
        // A normal Add inserts a genuinely blank drawing, not a hidden duplicate of the previous cel.
        frameSequence.insertBlank(clip.id, insert)
        clip.frames.toList().sortedByDescending { it.first }.forEach { (index, strokes) ->
            if (index >= insert) { clip.frames.remove(index); clip.frames[index + 1] = strokes }
        }
        clip.duration += 1
        doc.duration = max(doc.duration + 1, clip.start + clip.duration)
        frameSequence.ensureDuration(clip.id, clip.duration)
        doc.currentFrame = globalInsert.coerceIn(0, doc.duration - 1)
        commitStudioHistory()
        refresh()
    }

    private fun duplicateFrame() {
        val clip = doc.selectedClip
        if (clip == null || clip.kind != ClipKind.FLIPBOOK) { toast("Seleciona um Flipbook"); return }
        if (!saveNativeFrame()) { toast("Não foi possível guardar o frame atual."); return }
        val local = doc.localFrame(clip)
        val insert = local + 1
        val globalInsert = clip.start + insert
        frameSequence.insertDuplicate(clip.id, globalInsert - clip.start, local)
        val copy = clip.frames[local]?.map { StudioStroke(it.color, it.width, it.points.toMutableList()) }?.toMutableList() ?: mutableListOf()
        clip.frames.toList().sortedByDescending { it.first }.forEach { (index, strokes) ->
            if (index >= insert) { clip.frames.remove(index); clip.frames[index + 1] = strokes }
        }
        clip.frames[insert] = copy
        clip.duration += 1
        doc.duration = max(doc.duration + 1, clip.start + clip.duration)
        frameSequence.ensureDuration(clip.id, clip.duration)
        doc.currentFrame = globalInsert.coerceIn(0, doc.duration - 1)
        commitStudioHistory()
        refresh()
    }

    private fun deleteFrame() {
        val clip = doc.selectedClip
        if (clip == null || clip.kind != ClipKind.FLIPBOOK) { toast("Seleciona um Flipbook"); return }
        if (clip.duration <= 1) { toast("O Flipbook precisa de pelo menos um frame"); return }
        if (!saveNativeFrame()) { toast("Não foi possível guardar o frame atual."); return }
        val local = doc.localFrame(clip)
        val globalFrame = clip.start + local
        frameSequence.remove(clip.id, local)
        clip.frames.remove(local)
        clip.frames.toList().sortedBy { it.first }.forEach { (index, strokes) ->
            if (index > local) { clip.frames.remove(index); clip.frames[index - 1] = strokes }
        }
        clip.duration -= 1
        doc.duration = max(1, doc.tracks.flatMap { it.clips }.maxOfOrNull { it.start + it.duration } ?: 1)
        frameSequence.ensureDuration(clip.id, clip.duration)
        forceFrameReload = true
        doc.currentFrame = (clip.start + local - 1).coerceAtLeast(clip.start).coerceAtMost(doc.duration - 1)
        commitStudioHistory()
        refresh()
    }
    private fun addKeyframe() {
        val clip = doc.selectedClip ?: run { toast("Seleciona um conteúdo na timeline"); return }
        val local = doc.localFrame(clip); val pose = clip.poseAt(local)
        clip.setKey(StudioKey(local, pose.x, pose.y, pose.scale, pose.rotation, pose.opacity))
        commitStudioHistory()
        mode = StudioMode.KEYFRAME
        refresh(); toast("Quadro-chave criado no frame ${doc.currentFrame + 1}")
    }
    private fun togglePlayback() {
        playing = !playing
        playbackTickNanos = 0L
        if (playing) {
            saveMesh()
            Native.timelineReset(doc.currentFrame)
            handler.post(playback)
        } else {
            handler.removeCallbacks(playback)
        }
        refresh()
    }
    private fun refreshToolHighlights() {
        if (!::colorChip.isInitialized) return
        toolButtons.forEach { (key, button) ->
            button.background = ripple(
                bg(if (key == tool) Color.rgb(70, 73, 76) else Color.TRANSPARENT, 12),
                0x22FFFFFF
            )
        }
        if (::meshButton.isInitialized) {
            meshButton.background = ripple(
                bg(if (meshVisible) Color.rgb(70, 73, 76) else Color.TRANSPARENT, 12),
                0x22FFFFFF
            )
        }
        colorChip.setTextColor(brushColor)
    }

    private fun findPaintBrushIndex(): Int {
        return runCatching {
            for (group in Native.brushGroups(0)) {
                for (index in Native.brushesIn(0, group, false)) {
                    if ((Native.brushFlags(index) and 3) == 0) return index
                }
            }
            -1
        }.getOrDefault(-1)
    }

    private fun findSmudgeBrushIndex(): Int {
        return runCatching {
            for (group in Native.brushGroups(0)) {
                for (index in Native.brushesIn(0, group, false)) {
                    if ((Native.brushFlags(index) and 2) != 0) return index
                }
            }
            -1
        }.getOrDefault(-1)
    }

    private fun selectStudioTool(next: StudioTool) {
        if (next == StudioTool.SMUDGE && smudgeBrushIndex < 0) {
            smudgeBrushIndex = findSmudgeBrushIndex()
        }
        if (next == StudioTool.SMUDGE && smudgeBrushIndex < 0) {
            toast("Não existe um pincel Smudge carregado.")
            return
        }

        if (meshVisible) {
            meshVisible = false
            if (::meshOverlay.isInitialized) meshOverlay.meshEditingEnabled = false
        }

        when (next) {
            StudioTool.DRAW -> {
                if (paintBrushIndex >= 0) Native.selectBrush(false, paintBrushIndex)
                else Native.setTool(0)
            }
            StudioTool.SMUDGE -> {
                if (tool == StudioTool.DRAW) paintBrushIndex = Native.currentBrush(false)
                Native.selectBrush(false, smudgeBrushIndex)
            }
            StudioTool.ERASE -> Native.setTool(1)
            StudioTool.SELECT -> Native.setTool(3)
        }
        tool = next
        refreshToolHighlights()
        Native.setColor(brushColor)
        Native.setBrushValue(next == StudioTool.ERASE, 0, brushSize)
        refresh()
    }

    private fun showBrushPicker(target: StudioTool) {
        val indices = mutableListOf<Int>()
        for (group in Native.brushGroups(0)) {
            for (index in Native.brushesIn(0, group, false)) {
                val flags = Native.brushFlags(index)
                val include = when (target) {
                    StudioTool.DRAW -> (flags and 1) == 0 && (flags and 2) == 0
                    StudioTool.SMUDGE -> (flags and 2) != 0
                    StudioTool.ERASE -> (flags and 1) != 0
                    StudioTool.SELECT -> false
                }
                if (include) indices.add(index)
            }
        }
        if (indices.isEmpty()) {
            toast("Não há pincéis disponíveis para esta ferramenta.")
            return
        }

        val names = indices.map { Native.brushName(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(when (target) {
                StudioTool.DRAW -> "Pincéis"
                StudioTool.SMUDGE -> "Pincéis Smudge"
                StudioTool.ERASE -> "Borracha"
                StudioTool.SELECT -> "Ferramenta"
            })
            .setItems(names) { _, which ->
                val selected = indices[which]
                when (target) {
                    StudioTool.DRAW -> {
                        paintBrushIndex = selected
                        Native.selectBrush(false, selected)
                    }
                    StudioTool.SMUDGE -> {
                        smudgeBrushIndex = selected
                        Native.selectBrush(false, selected)
                    }
                    StudioTool.ERASE -> Native.selectBrush(true, selected)
                    StudioTool.SELECT -> Native.setTool(3)
                }
                tool = target
                refreshToolHighlights()
                Native.setColor(brushColor)
                Native.setBrushValue(target == StudioTool.ERASE, 0, brushSize)
                refresh()
            }
            .show()
    }

    private fun showColorPalette() {
        val palette = arrayOf(
            "Preto", "Branco", "Cinza", "Vermelho", "Laranja", "Amarelo",
            "Verde", "Verde-água", "Azul", "Azul-claro", "Roxo", "Rosa"
        )
        val colors = intArrayOf(
            Color.BLACK, Color.WHITE, Color.rgb(125, 125, 125), Color.rgb(220, 55, 65),
            Color.rgb(240, 125, 45), Color.rgb(245, 205, 65), Color.rgb(55, 160, 95),
            Color.rgb(50, 175, 165), Color.rgb(45, 90, 210), Color.rgb(80, 175, 235),
            Color.rgb(145, 85, 205), Color.rgb(230, 105, 160)
        )
        AlertDialog.Builder(this)
            .setTitle("Cor ativa — arrasta o círculo para preencher")
            .setItems(palette) { _, which ->
                brushColor = colors[which]
                Native.setColor(brushColor)
                colorChip.setTextColor(brushColor)
                refresh()
            }
            .show()
    }

    private fun indexNativeFrameFiles() {
        // Import legacy CPD files only for the selected raster clip.
        doc.selectedClip?.takeIf { it.kind == ClipKind.FLIPBOOK }?.let { clip ->
            frameSequence.initializeLegacy(clip.id, clip.duration)
        }
        doc.tracks.flatMap { it.clips }.forEach { clip ->
            if (clip.kind == ClipKind.FLIPBOOK) {
                val storedFrames = frameSequence.clipDuration(clip.id)
                val vectorFrames = (clip.frames.keys.maxOrNull()?.plus(1)) ?: 0
                if (storedFrames > 0 && storedFrames < clip.duration) {
                    clip.duration = max(1, storedFrames.coerceAtLeast(vectorFrames))
                }
            }
            frameSequence.ensureDuration(clip.id, clip.duration)
        }
        doc.duration = max(1, doc.tracks.flatMap { it.clips }
            .maxOfOrNull { it.start + it.duration } ?: 1)
        doc.currentFrame = doc.currentFrame.coerceIn(0, doc.duration - 1)
    }

    private fun loadFrameThumbnails() {
        frameThumbnails.values.forEach { if (!it.isRecycled) it.recycle() }
        frameThumbnails.clear()
    }

    private fun previewBitmap(source: File, maxSize: Int, withPaper: Boolean): Bitmap? {
        if (!source.isFile) return null
        val modified = source.lastModified()
        val length = source.length()
        val key = "${source.absolutePath}|${maxSize}|${withPaper}|${modified}|${length}"
        val cached = frameThumbnails.remove(key)
        if (cached != null && !cached.isRecycled) {
            frameThumbnails[key] = cached
            return cached
        }

        val previewDirectory = File(sourceProject.dir(this), "animation/previews")
        if (!previewDirectory.exists()) previewDirectory.mkdirs()
        val output = File(previewDirectory, "preview_${Integer.toHexString(key.hashCode())}.png")
        if (!output.isFile || output.length() == 0L || output.lastModified() < modified) {
            val rendered = runCatching {
                Native.saveProjectPreview(source.absolutePath, output.absolutePath, maxSize, withPaper)
            }.getOrDefault(false)
            if (!rendered) return null
        }

        val bitmap = runCatching { BitmapFactory.decodeFile(output.absolutePath) }.getOrNull() ?: return null
        frameThumbnails[key] = bitmap
        var cachedBytes = frameThumbnails.values.sumOf {
            if (!it.isRecycled) it.allocationByteCount.toLong() else 0L
        }
        while (frameThumbnails.size > 24 || cachedBytes > 18L * 1024L * 1024L) {
            val oldest = frameThumbnails.entries.firstOrNull() ?: break
            frameThumbnails.remove(oldest.key)
            if (!oldest.value.isRecycled) cachedBytes -= oldest.value.allocationByteCount.toLong()
            // Overlays and ImageViews release their references as their next frame is drawn.
        }
        return bitmap
    }

    private fun invalidatePreviewsFor(source: File) {
        val prefix = source.absolutePath + "|"
        val keys = frameThumbnails.keys.filter { it.startsWith(prefix) }
        val previewDirectory = File(sourceProject.dir(this), "animation/previews")
        keys.forEach { key ->
            frameThumbnails.remove(key)
            File(previewDirectory, "preview_${Integer.toHexString(key.hashCode())}.png").delete()
        }
    }

    private fun liveFrameThumbnail(): Bitmap? {
        if (nativeFrame < 0 || nativeFrame != doc.currentFrame || nativeFrameClipId <= 0L) return null
        val revision = runCatching { Native.docContentRevision() }.getOrDefault(-1L)
        if (revision < 0L) return null
        val clipId = nativeFrameClipId
        val sourcePath = loadedNativeFramePath
        if (livePreviewFrame == nativeFrame && livePreviewRevision == revision &&
            livePreviewClipId == clipId && livePreviewSourcePath == sourcePath &&
            livePreviewBitmap != null && !livePreviewBitmap!!.isRecycled) return livePreviewBitmap

        val directory = File(sourceProject.dir(this), "animation/previews")
        if (!directory.exists()) directory.mkdirs()
        val output = File(directory, "live_current_frame.png")
        val saved = runCatching { Native.saveThumbnail(output.absolutePath, 112) }.getOrDefault(false)
        if (!saved) return null
        val decoded = runCatching { BitmapFactory.decodeFile(output.absolutePath) }.getOrNull() ?: return null
        livePreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
        livePreviewBitmap = decoded
        livePreviewFrame = nativeFrame
        livePreviewRevision = revision
        livePreviewClipId = clipId
        livePreviewSourcePath = sourcePath
        return decoded
    }

    private fun thumbnailForFrame(clipId: Long, localFrame: Int): Bitmap? {
        if (clipId == nativeFrameClipId && localFrame == nativeFrameLocalFrame &&
            nativeFrame == doc.currentFrame) {
            liveFrameThumbnail()?.let { return it }
        }
        val source = frameSequence.sourceFile(clipId, localFrame) ?: return null
        return previewBitmap(source, 112, true)
    }

    private fun saveNativeFrame(): Boolean {
        if (nativeFrame < 0 || !::sourceProject.isInitialized) return true
        val currentRevision = runCatching { Native.docContentRevision() }.getOrDefault(-1L)
        if (currentRevision < 0L) return false
        if (currentRevision == nativeFrameRevision) return true

        val clipId = nativeFrameClipId
        val localFrame = nativeFrameLocalFrame
        if (clipId <= 0L || localFrame < 0) return true
        val target = frameSequence.assetFileForWrite(clipId, localFrame)
        target.parentFile?.mkdirs()
        val path = target.absolutePath
        val saved = runCatching { Native.saveProject(path) }.getOrDefault(false)
        if (!saved) return false

        invalidatePreviewsFor(target)
        frameSequence.markSaved(clipId, localFrame, target)
        // Persist the stable frame-slot reference immediately; otherwise a process kill can orphan this cel.
        val metadataFile = File(File(sourceProject.dir(this), "animation"), "clip_paint_studio.json")
        metadataFile.parentFile?.mkdirs()
        val metadataSaved = runCatching {
            Native.studioSaveProject(metadataFile.absolutePath, studioSnapshot())
        }.getOrDefault(false)
        if (!metadataSaved) {
            toast("O desenho foi salvo, mas a sequência de frames não pôde ser atualizada.")
        }
        nativeFrameRevision = runCatching { Native.docContentRevision() }.getOrDefault(currentRevision)
        loadedNativeFramePath = path
        loadedNativeClipId = clipId

        if (nativeFrame == 0) {
            sourceProject.modified = System.currentTimeMillis()
            ProjectStore.save(this, sourceProject)
        }
        if (::timeline.isInitialized) timeline.invalidate()
        if (::miniFlipbookPanel.isInitialized && miniFlipbookVisible) refreshMiniFlipbook()
        if (::onionOverlay.isInitialized) refreshOnionSkin()
        return true
    }

    private fun openNativeFrame(frame: Int) {
        if (!::sourceProject.isInitialized) return
        val selected = doc.selectedClip
        val clipId = selected?.id ?: -1L
        val localFrame = if (selected != null && frame in selected.start until selected.start + selected.duration) {
            frame - selected.start
        } else {
            -1
        }
        if (nativeFrame == frame && nativeFrameClipId == clipId &&
            nativeFrameLocalFrame == localFrame && !forceFrameReload) return

        if (nativeFrame >= 0 && !saveNativeFrame()) {
            toast("Não foi possível guardar o frame atual; a troca foi cancelada.")
            return
        }

        val source = if (clipId > 0L && localFrame >= 0) {
            frameSequence.sourceFile(clipId, localFrame)
        } else {
            null
        }
        val sourcePath = source?.absolutePath
        val sourceChanged = nativeFrame < 0 || loadedNativeClipId != clipId || loadedNativeFramePath != sourcePath
        if (sourceChanged) {
            val firstFrame = nativeFrame < 0
            val opened = runCatching {
                if (sourcePath == null) {
                    if (firstFrame) Native.openProject("", sourceProject.w, sourceProject.h, sourceProject.transparent, sourceProject.dpi)
                    else Native.openFrameProject("", sourceProject.w, sourceProject.h, sourceProject.transparent, sourceProject.dpi)
                } else if (firstFrame) {
                    Native.openProject(sourcePath, sourceProject.w, sourceProject.h, sourceProject.transparent, sourceProject.dpi)
                } else {
                    Native.openFrameProject(sourcePath, sourceProject.w, sourceProject.h, sourceProject.transparent, sourceProject.dpi)
                }
            }.getOrDefault(false)
            if (!opened) {
                toast("Não foi possível abrir o frame ${frame + 1}")
                return
            }
            loadedNativeFramePath = sourcePath
            loadedNativeClipId = clipId
            if (firstFrame) {
                Native.setMargins(0f, 0f)
                Native.fitView()
            }
        }

        nativeFrame = frame
        nativeFrameClipId = clipId
        nativeFrameLocalFrame = localFrame
        nativeFrameRevision = Native.docContentRevision()
        when (tool) {
            StudioTool.DRAW -> Native.setTool(0)
            StudioTool.SMUDGE -> if (smudgeBrushIndex >= 0) Native.selectBrush(false, smudgeBrushIndex) else Native.setTool(0)
            StudioTool.ERASE -> Native.setTool(1)
            StudioTool.SELECT -> Native.setTool(3)
        }
        Native.setColor(brushColor)
        Native.setBrushValue(tool == StudioTool.ERASE, 0, brushSize)
        if (sourceChanged) Native.requestRender()
        forceFrameReload = false
    }

    private fun currentFrameAlphaMask(): Bitmap? {
        if (nativeFrame < 0 || nativeFrame != doc.currentFrame ||
            nativeFrameClipId != (doc.selectedClip?.id ?: -1L)) return null
        val revision = runCatching { Native.docContentRevision() }.getOrDefault(-1L)
        if (revision < 0L) return null
        val clipId = nativeFrameClipId
        val sourcePath = loadedNativeFramePath
        val cached = onionFrameMaskBitmap
        if (onionFrameMask == nativeFrame && onionFrameMaskRevision == revision &&
            onionFrameMaskClipId == clipId && onionFrameMaskSourcePath == sourcePath &&
            cached != null && !cached.isRecycled) return cached

        val directory = File(sourceProject.dir(this), "animation/previews")
        if (!directory.exists()) directory.mkdirs()
        val output = File(directory, "live_current_alpha.png")
        val rendered = runCatching {
            Native.saveActivePreview(output.absolutePath, 768, false)
        }.getOrDefault(false)
        if (!rendered) return null
        val decoded = runCatching { BitmapFactory.decodeFile(output.absolutePath) }.getOrNull() ?: return null

        val previous = onionFrameMaskBitmap
        onionOverlay.setLayers(emptyList(), decoded)
        if (previous != null && previous !== decoded && !previous.isRecycled) previous.recycle()
        onionFrameMaskBitmap = decoded
        onionFrameMask = nativeFrame
        onionFrameMaskRevision = revision
        onionFrameMaskClipId = clipId
        onionFrameMaskSourcePath = sourcePath
        return decoded
    }

    private fun refreshOnionSkin() {
        if (!::onionOverlay.isInitialized) return
        val clip = doc.selectedClip
        if (!doc.onion || playing || !::frameSequence.isInitialized ||
            clip == null || clip.kind != ClipKind.FLIPBOOK ||
            doc.currentFrame !in clip.start until (clip.start + clip.duration)) {
            onionOverlay.setLayers(emptyList(), null)
            return
        }

        val currentLocal = doc.localFrame(clip)
        val currentPath = frameSequence.sourceFile(clip.id, currentLocal)?.absolutePath
        val seen = mutableSetOf<String>()
        if (currentPath != null) seen.add(currentPath)
        val layers = mutableListOf<OnionSkinOverlayView.Layer>()

        fun appendFrame(localFrame: Int, tint: Int, alpha: Float) {
            if (localFrame !in 0 until clip.duration) return
            val source = frameSequence.sourceFile(clip.id, localFrame) ?: return
            val sourcePath = source.absolutePath
            if (!source.isFile || !seen.add(sourcePath)) return
            val bitmap = previewBitmap(source, 768, false) ?: return
            layers.add(OnionSkinOverlayView.Layer(bitmap, tint, alpha.coerceIn(0f, 0.8f)))
        }

        for (offset in doc.onionPreviousCount.coerceIn(0, 3) downTo 1) {
            appendFrame(currentLocal - offset, doc.onionPreviousColor,
                doc.onionOpacity / offset.toFloat())
        }
        for (offset in doc.onionNextCount.coerceIn(0, 3) downTo 1) {
            appendFrame(currentLocal + offset, doc.onionNextColor,
                doc.onionOpacity / offset.toFloat())
        }
        val activeMask = if (layers.isNotEmpty()) currentFrameAlphaMask() else null
        onionOverlay.setLayers(layers, activeMask)
    }

    private fun posePoint(ev: MotionEvent, index: Int): Pair<Float, Float>? {
        val p = runCatching { Native.screenToDoc(ev.getX(index), ev.getY(index)) }.getOrNull()
        return if (p != null && p.size >= 2 && p[0].isFinite() && p[1].isFinite()) Pair(p[0], p[1]) else null
    }

    private fun beginMultiPoseGesture(ev: MotionEvent, first: Int, second: Int) {
        val a = posePoint(ev, first) ?: return
        val b = posePoint(ev, second) ?: return
        poseGestureStartPose = poseGestureCurrentPose
        poseGestureAnchorX = (a.first + b.first) * 0.5f
        poseGestureAnchorY = (a.second + b.second) * 0.5f
        val dx = b.first - a.first
        val dy = b.second - a.second
        poseGestureStartSpan = max(0.001f, sqrt(dx * dx + dy * dy))
        poseGestureStartAngle = atan2(dy, dx)
        poseGestureMulti = true
    }

    private fun handlePoseGesture(ev: MotionEvent): Boolean {
        if (mode == StudioMode.COMPOSE) {
            val track = doc.tracks.getOrNull(doc.selectedTrack)
            if (track != null && (track.locked || !track.visible)) {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    toast(if (track.locked) "Faixa bloqueada" else "Faixa oculta")
                }
                return true
            }
            return false
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val clip = doc.selectedClip ?: return false
                if (doc.currentFrame < clip.start || doc.currentFrame >= clip.start + clip.duration) return false
                val point = posePoint(ev, 0) ?: return false
                val pose = clip.poseAt(doc.localFrame(clip))
                poseGestureActive = true
                poseGestureChanged = false
                poseGestureMulti = false
                poseGestureClipId = clip.id
                poseGestureFrame = doc.localFrame(clip)
                poseGestureStartPose = pose
                poseGestureOriginalPose = pose
                poseGestureCurrentPose = pose
                poseGestureAnchorX = point.first
                poseGestureAnchorY = point.second
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!poseGestureActive) return false
                if (ev.pointerCount >= 2) beginMultiPoseGesture(ev, 0, 1)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!poseGestureActive) return false
                val start = poseGestureStartPose ?: return true
                val current = poseGestureCurrentPose ?: start
                val w = max(1, Native.docWidth()).toFloat()
                val h = max(1, Native.docHeight()).toFloat()
                val next = if (poseGestureMulti && ev.pointerCount >= 2) {
                    val a = posePoint(ev, 0) ?: return true
                    val b = posePoint(ev, 1) ?: return true
                    val cx = (a.first + b.first) * 0.5f
                    val cy = (a.second + b.second) * 0.5f
                    val dx = b.first - a.first
                    val dy = b.second - a.second
                    val span = max(0.001f, sqrt(dx * dx + dy * dy))
                    val angle = atan2(dy, dx)
                    var angleDelta = angle - poseGestureStartAngle
                    val twoPi = (2.0 * PI).toFloat()
                    val pi = PI.toFloat()
                    while (angleDelta > pi) angleDelta -= twoPi
                    while (angleDelta < -pi) angleDelta += twoPi
                    StudioPose(
                        (start.x + (cx - poseGestureAnchorX) / w).coerceIn(-4f, 4f),
                        (start.y + (cy - poseGestureAnchorY) / h).coerceIn(-4f, 4f),
                        (start.scale * span / poseGestureStartSpan).coerceIn(0.02f, 20f),
                        start.rotation + angleDelta * 180f / pi,
                        start.opacity
                    )
                } else {
                    val point = posePoint(ev, 0) ?: return true
                    StudioPose(
                        (start.x + (point.first - poseGestureAnchorX) / w).coerceIn(-4f, 4f),
                        (start.y + (point.second - poseGestureAnchorY) / h).coerceIn(-4f, 4f),
                        start.scale, start.rotation, start.opacity
                    )
                }
                val changed = abs(next.x - current.x) > 0.00001f ||
                    abs(next.y - current.y) > 0.00001f ||
                    abs(next.scale - current.scale) > 0.0001f ||
                    abs(next.rotation - current.rotation) > 0.01f
                if (changed) {
                    poseGestureChanged = true
                    poseGestureCurrentPose = next
                    Native.setAnimationPose(next.x, next.y, next.scale, next.rotation, next.opacity)
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (!poseGestureActive) return false
                val remaining = (0 until ev.pointerCount).filter { it != ev.actionIndex }
                when {
                    remaining.size >= 2 -> beginMultiPoseGesture(ev, remaining[0], remaining[1])
                    remaining.size == 1 -> {
                        val point = posePoint(ev, remaining[0])
                        if (point != null) {
                            poseGestureStartPose = poseGestureCurrentPose
                            poseGestureAnchorX = point.first
                            poseGestureAnchorY = point.second
                            poseGestureMulti = false
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!poseGestureActive) return false
                finishPoseGesture(commit = true)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (!poseGestureActive) return false
                finishPoseGesture(commit = false)
                return true
            }
        }
        return poseGestureActive
    }

    private fun finishPoseGesture(commit: Boolean) {
        val clip = doc.tracks.asSequence().flatMap { it.clips.asSequence() }
            .firstOrNull { it.id == poseGestureClipId }
        val pose = poseGestureCurrentPose
        val original = poseGestureOriginalPose
        val changed = commit && poseGestureChanged && clip != null && pose != null && original != null &&
            (abs(pose.x - original.x) > 0.00001f || abs(pose.y - original.y) > 0.00001f ||
                abs(pose.scale - original.scale) > 0.0001f || abs(pose.rotation - original.rotation) > 0.01f ||
                abs(pose.opacity - original.opacity) > 0.0001f)

        if (changed && clip != null && pose != null) {
            clip.setKey(StudioKey(poseGestureFrame, pose.x, pose.y, pose.scale, pose.rotation, pose.opacity))
            commitStudioHistory()
        }

        poseGestureActive = false
        poseGestureChanged = false
        poseGestureMulti = false
        poseGestureClipId = -1L
        poseGestureStartPose = null
        poseGestureOriginalPose = null
        poseGestureCurrentPose = null
        if (!commit) syncNativeAnimationPose()
        refresh()
    }

    private fun syncNativeAnimationPose() {
        val clip = doc.selectedClip
        val inAnimationMode = mode == StudioMode.PERFORM || mode == StudioMode.KEYFRAME
        if (!inAnimationMode || clip == null ||
            doc.currentFrame < clip.start || doc.currentFrame >= clip.start + clip.duration) {
            Native.clearAnimationPose()
            return
        }
        val pose = clip.poseAt(doc.localFrame(clip))
        Native.setAnimationPose(pose.x, pose.y, pose.scale, pose.rotation, pose.opacity)
    }

    private fun refresh() {
        val selectedClip = doc.selectedClip
        val expectedClipId = selectedClip?.id ?: -1L
        val expectedLocalFrame = selectedClip?.takeIf {
            doc.currentFrame in it.start until (it.start + it.duration)
        }?.let { doc.localFrame(it) } ?: -1
        if (::drawingCanvas.isInitialized &&
            (nativeFrame != doc.currentFrame ||
                nativeFrameClipId != expectedClipId ||
                nativeFrameLocalFrame != expectedLocalFrame)) {
            openNativeFrame(doc.currentFrame)
        }
        syncNativeAnimationPose()
        if (::meshOverlay.isInitialized) {
            if (playing) {
                // Mesh JSON is not loaded/saved for every frame during playback.
                meshOverlay.meshEditingEnabled = false
            } else {
                syncMeshForCurrentTarget()
                meshOverlay.meshEditingEnabled = meshVisible
                meshOverlay.invalidate()
            }
        }
        if (::drawingCanvas.isInitialized && !playing) {
            Native.setColor(brushColor)
            Native.setBrushValue(tool == StudioTool.ERASE, 0, brushSize)
            Native.requestRender()
        }
        if (::timeline.isInitialized) {
            if (timelineLayoutDuration != doc.duration || timelineLayoutTrackCount != doc.tracks.size) {
                val contentHeight = timeline.contentHeightPx()
                timelineScroll.layoutParams = FrameLayout.LayoutParams(-1, contentHeight)
                timeline.resizeForContent()
                timelineLayoutDuration = doc.duration
                timelineLayoutTrackCount = doc.tracks.size
            }
            timeline.invalidate()
        }
        if (::miniFlipbookPanel.isInitialized && miniFlipbookVisible) refreshMiniFlipbook()
        if (::frameSequence.isInitialized) {
            doc.tracks.flatMap { it.clips }.forEach { clip ->
                frameSequence.ensureDuration(clip.id, clip.duration)
            }
        }
        if (::onionOverlay.isInitialized) refreshOnionSkin()
        if (::status.isInitialized) status.text =
            "${mode.title}  •  ${doc.currentFrame + 1}/${doc.duration}  •  ${doc.fps} FPS"
        refreshToolHighlights()
        if (::onionButton.isInitialized) {
            onionButton.setImageResource(
                if (doc.onion) R.drawable.ic_gms_visibility else R.drawable.ic_gms_visibility_off
            )
            onionButton.contentDescription =
                if (doc.onion) "Desativar Onion Skin" else "Ativar Onion Skin"
            onionButton.background = ripple(
                bg(if (doc.onion) Color.rgb(70, 73, 76) else Color.TRANSPARENT, 12),
                0x22FFFFFF
            )
        }
        if (::playbackButton.isInitialized) {
            playbackButton.setImageResource(
                if (playing) R.drawable.ic_gms_pause else R.drawable.ic_gms_play_arrow
            )
            playbackButton.contentDescription = if (playing) "Pausar" else "Reproduzir"
        }
        if (!playing) modeButtons.forEach { (m, b) ->
            b.background = ripple(bg(if (m == mode) Color.rgb(70, 73, 76) else Color.TRANSPARENT, 12), 0x22FFFFFF)
        }
    }


    // ---------------------------------------------------------------- malha triangular

    private fun meshFile(key: String): File {
        return File(File(sourceProject.dir(this), "animation/meshes"), "mesh_$key.json")
    }

    private fun syncMeshForCurrentTarget() {
        val key = "${doc.currentFrame}_${Native.activeLayer()}"
        if (key == meshTargetKey) return
        saveMesh()
        meshModel = MeshModel()
        val file = meshFile(key)
        if (Native.meshLoad(file.absolutePath)) {
            meshModel.reloadFromNative()
        } else {
            // One-time import of mesh JSON saved by previous Clip Paint builds.
            val legacy = Native.studioLoadProject(file.absolutePath)
            if (legacy != null) {
                runCatching {
                    meshModel = MeshModel.fromLegacyJson(JSONObject(legacy))
                    if (meshModel.rest.isNotEmpty()) Native.meshSave(file.absolutePath)
                }.onFailure { toast("Não foi possível importar a malha antiga") }
            }
        }
        meshTargetKey = key
        meshOverlay.model = meshModel
    }

    private fun saveMesh() {
        if (meshTargetKey.isBlank() || !::sourceProject.isInitialized) return
        runCatching {
            val file = meshFile(meshTargetKey)
            if (meshModel.rest.isEmpty()) {
                Native.studioDeleteProjectFile(file.absolutePath)
            } else if (!Native.meshSave(file.absolutePath)) {
                toast("Não foi possível guardar a malha.")
            }
        }.onFailure { toast("Erro ao guardar malha: ${it.message}") }
    }

    private fun showMeshMenu() {
        val choices = arrayOf(
            "Desenhar malha",
            "Transformar pontos",
            "Smudge Mesh",
            "Gerar malha automaticamente",
            "Espaçamento, raio e força",
            "Aplicar deformação",
            "Ocultar malha",
            "Limpar malha"
        )
        AlertDialog.Builder(this).setTitle("Malha triangular").setItems(choices) { _, index ->
            when (index) {
                0 -> {
                    meshVisible = true
                    meshOverlay.mode = MeshEditMode.ADD
                    toast("Arrasta o dedo sobre a camada para colocar os pontos")
                }
                1 -> {
                    if (!meshModel.isUsable) toast("Cria ou gera primeiro uma malha com pelo menos 3 pontos")
                    else { meshVisible = true; meshOverlay.mode = MeshEditMode.TRANSFORM }
                }
                2 -> {
                    if (!meshModel.isUsable) toast("Cria ou gera primeiro uma malha com pelo menos 3 pontos")
                    else { meshVisible = true; meshOverlay.mode = MeshEditMode.SMUDGE }
                }
                3 -> generateMeshForActiveLayer()
                4 -> showMeshSettings()
                5 -> {
                    if (applyMeshDeformation()) {
                        meshModel.bindToCurrentPose()
                        saveMesh()
                        toast("Deformação aplicada à camada")
                    }
                }
                6 -> { meshVisible = false; saveMesh() }
                7 -> {
                    meshModel.clear()
                    meshVisible = false
                    saveMesh()
                    toast("Malha removida. Para reverter pixels deformados, usa Desfazer.")
                }
            }
            refresh()
        }.show()
    }

    private fun generateMeshForActiveLayer() {
        val bounds = runCatching { Native.activeLayerBounds() }.getOrNull()
        if (bounds == null || bounds.size < 4 || bounds[0] < 0f || bounds[2] <= bounds[0] || bounds[3] <= bounds[1]) {
            toast("A camada selecionada está vazia. Desenha ou seleciona uma camada com conteúdo.")
            return
        }
        val actualSpacing = meshModel.createGrid(bounds[0], bounds[1], bounds[2], bounds[3], meshOverlay.pointSpacing)
        meshVisible = true
        meshOverlay.mode = MeshEditMode.TRANSFORM
        saveMesh()
        toast("Malha gerada: ${meshModel.rest.size} pontos, espaçamento ${actualSpacing.toInt()} px")
    }

    private fun applyMeshDeformation(): Boolean {
        if (!meshModel.isUsable) {
            toast("A malha precisa de pelo menos 3 pontos e 1 triângulo")
            return false
        }
        val ok = runCatching {
            Native.deformActiveLayer(meshModel.restArray(), meshModel.posedArray(), meshModel.triangleArray())
        }.getOrElse {
            toast("Falha na deformação: ${it.message}")
            false
        }
        if (!ok) toast("Não foi possível deformar. Verifica se a camada não está bloqueada.")
        else {
            Native.requestRender()
        }
        return ok
    }

    private fun showMeshSettings() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        fun addSlider(title: String, minValue: Int, maxValue: Int, initial: Int, apply: (Int) -> Unit) {
            val valueLabel = label("$title: $initial", 13f, Color.DKGRAY)
            panel.addView(valueLabel, LinearLayout.LayoutParams(-1, dp(28)))
            panel.addView(SeekBar(this).apply {
                max = maxValue - minValue
                progress = (initial - minValue).coerceIn(0, max)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        val value = minValue + progress
                        valueLabel.text = "$title: $value"
                        apply(value)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }, LinearLayout.LayoutParams(-1, dp(42)))
        }
        addSlider("Espaçamento", 24, 240, meshOverlay.pointSpacing.toInt()) { meshOverlay.pointSpacing = it.toFloat() }
        addSlider("Raio Smudge", 30, 360, meshOverlay.smudgeRadius.toInt()) { meshOverlay.smudgeRadius = it.toFloat() }
        addSlider("Força Smudge (%)", 5, 100, (meshOverlay.smudgeStrength * 100).toInt()) { meshOverlay.smudgeStrength = it / 100f }
        AlertDialog.Builder(this).setTitle("Definições da malha").setView(panel)
            .setPositiveButton("Concluído", null).show()
    }

    private fun studioSnapshot(): String {
        val root = JSONObject()
            .put("fps", doc.fps)
            .put("duration", doc.duration)
            .put("currentFrame", doc.currentFrame)
            .put("selectedTrack", doc.selectedTrack)
            .put("selectedClipId", doc.selectedClipId)
            .put("onion", doc.onion)
            .put("onionPreviousCount", doc.onionPreviousCount)
            .put("onionNextCount", doc.onionNextCount)
            .put("onionOpacity", doc.onionOpacity.toDouble())
            .put("onionPreviousColor", doc.onionPreviousColor)
            .put("onionNextColor", doc.onionNextColor)
            .put("frameSheets", frameSequence.toJson())
            .put("nextId", doc.nextId)
        val selected = JSONArray()
        doc.selectedIds.forEach { selected.put(it) }
        root.put("selectedIds", selected)

        val tracks = JSONArray()
        doc.tracks.forEach { track ->
            val tj = JSONObject().put("id", track.id).put("name", track.name)
                .put("visible", track.visible).put("locked", track.locked)
            val clips = JSONArray()
            track.clips.forEach { clip ->
                val cj = JSONObject().put("id", clip.id).put("name", clip.name).put("kind", clip.kind.name)
                    .put("start", clip.start).put("duration", clip.duration).put("text", clip.text)
                    .put("baseX", clip.baseX).put("baseY", clip.baseY).put("baseScale", clip.baseScale)
                    .put("baseRotation", clip.baseRotation).put("baseOpacity", clip.baseOpacity)
                val frames = JSONObject()
                clip.frames.forEach { (frame, strokes) ->
                    val arr = JSONArray()
                    strokes.forEach { stroke ->
                        val pts = JSONArray()
                        stroke.points.forEach { pts.put(JSONArray().put(it.x).put(it.y)) }
                        arr.put(JSONObject().put("color", stroke.color).put("width", stroke.width).put("points", pts))
                    }
                    frames.put(frame.toString(), arr)
                }
                cj.put("frames", frames)
                val keys = JSONArray()
                clip.keys.forEach { key ->
                    keys.put(JSONObject().put("frame", key.frame).put("x", key.x).put("y", key.y)
                        .put("scale", key.scale).put("rotation", key.rotation).put("opacity", key.opacity))
                }
                cj.put("keys", keys)
                clips.put(cj)
            }
            tj.put("clips", clips)
            tracks.put(tj)
        }
        root.put("tracks", tracks)
        return root.toString()
    }

    private fun commitStudioHistory() {
        runCatching { Native.studioHistoryCommit(studioSnapshot()) }
    }

    private fun applyStudioHistory(snapshot: String?) {
        if (snapshot == null) return
        try {
            val file = File(File(sourceProject.dir(this), "animation"), "clip_paint_studio.json")
            if (!Native.studioSaveProject(file.absolutePath, snapshot)) {
                toast("Não foi possível gravar o estado da timeline.")
                return
            }
            Native.animationClearAll()
            load()
            nativeFrame = -1
            nativeFrameClipId = -1L
            nativeFrameLocalFrame = -1
            loadedNativeClipId = -1L
            nativeFrameRevision = -1L
            loadedNativeFramePath = null
            indexNativeFrameFiles()
            refresh()
        } catch (e: Exception) {
            toast("Não foi possível restaurar o estado: ${e.message}")
        }
    }

    private fun undoAll() {
        val snapshot = Native.studioHistoryUndo()
        if (snapshot != null) {
            applyStudioHistory(snapshot)
            return
        }
        Native.undo()
        runCatching { meshModel.reloadFromNative(); saveMesh() }
        Native.requestRender()
        refresh()
    }

    private fun redoAll() {
        val snapshot = Native.studioHistoryRedo()
        if (snapshot != null) {
            applyStudioHistory(snapshot)
            return
        }
        Native.redo()
        runCatching { meshModel.reloadFromNative(); saveMesh() }
        Native.requestRender()
        refresh()
    }

    private fun save(): Boolean {
        if (!saveNativeFrame()) {
            toast("Não foi possível guardar o desenho atual.")
            return false
        }
        return try {
            val path = File(File(sourceProject.dir(this), "animation"), "clip_paint_studio.json").absolutePath
            Native.studioSaveProject(path, studioSnapshot())
        } catch (e: Exception) {
            toast("Erro ao guardar: ${e.message}")
            false
        }
    }
    private fun load() {
        try {
            val file = File(File(sourceProject.dir(this), "animation"), "clip_paint_studio.json")
            val content = Native.studioLoadProject(file.absolutePath) ?: return
            val root = JSONObject(content)
            doc.fps = root.optInt("fps", 12).coerceIn(1, 60)
            doc.duration = root.optInt("duration", 96).coerceIn(1, 2000)
            doc.currentFrame = root.optInt("currentFrame", 0).coerceIn(0, doc.duration - 1)
            doc.selectedTrack = 0
            doc.selectedClipId = -1L
            doc.selectedIds.clear()
            doc.nextId = root.optLong("nextId", 2L).coerceAtLeast(2L)
            doc.onion = root.optBoolean("onion", true)
            doc.onionPreviousCount = root.optInt("onionPreviousCount", 1).coerceIn(0, 3)
            doc.onionNextCount = root.optInt("onionNextCount", 1).coerceIn(0, 3)
            doc.onionOpacity = root.optDouble("onionOpacity", 0.32).toFloat().coerceIn(0f, 0.8f)
            doc.onionPreviousColor = root.optInt("onionPreviousColor", Color.rgb(245, 78, 88))
            doc.onionNextColor = root.optInt("onionNextColor", Color.rgb(70, 175, 255))
            val legacyFrameSlots = root.optJSONArray("frameSlots")
            val frameSheets = root.optJSONObject("frameSheets")
            doc.tracks.clear()
            val tracks = root.optJSONArray("tracks") ?: JSONArray()
            for (i in 0 until tracks.length()) {
                val tj = tracks.getJSONObject(i)
                val track = StudioTrack(tj.optLong("id", i + 1L), tj.optString("name", "Faixa ${i + 1}"), tj.optBoolean("visible", true), tj.optBoolean("locked", false))
                val clips = tj.optJSONArray("clips") ?: JSONArray()
                for (j in 0 until clips.length()) {
                    val cj = clips.getJSONObject(j)
                    val kind = runCatching { ClipKind.valueOf(cj.optString("kind", "FLIPBOOK")) }.getOrDefault(ClipKind.FLIPBOOK)
                    val clip = StudioClip(cj.optLong("id", doc.nextId++), cj.optString("name", "Conteúdo"), kind, cj.optInt("start"), cj.optInt("duration", 24), cj.optString("text"),
                        cj.optDouble("baseX").toFloat(), cj.optDouble("baseY").toFloat(), cj.optDouble("baseScale", 1.0).toFloat(), cj.optDouble("baseRotation").toFloat(), cj.optDouble("baseOpacity", 1.0).toFloat())
                    val frames = cj.optJSONObject("frames") ?: JSONObject()
                    frames.keys().forEach { key ->
                        val arr = frames.optJSONArray(key) ?: JSONArray(); val strokes = mutableListOf<StudioStroke>()
                        for (k in 0 until arr.length()) {
                            val sj = arr.getJSONObject(k); val pts = sj.optJSONArray("points") ?: JSONArray()
                            val stroke = StudioStroke(sj.optInt("color", Color.BLACK), sj.optDouble("width", 4.0).toFloat())
                            for (q in 0 until pts.length()) { val pt = pts.getJSONArray(q); stroke.points.add(StudioPoint(pt.getDouble(0).toFloat(), pt.getDouble(1).toFloat())) }
                            strokes.add(stroke)
                        }
                        clip.frames[key.toInt()] = strokes
                    }
                    val keys = cj.optJSONArray("keys") ?: JSONArray()
                    for (k in 0 until keys.length()) {
                        val q = keys.getJSONObject(k)
                        clip.keys.add(StudioKey(q.optInt("frame"), q.optDouble("x").toFloat(), q.optDouble("y").toFloat(),
                            q.optDouble("scale", 1.0).toFloat(), q.optDouble("rotation").toFloat(), q.optDouble("opacity", 1.0).toFloat()))
                    }
                    clip.keys.sortBy { it.frame }
                    clip.syncNativeState()
                    track.clips.add(clip); doc.nextId = max(doc.nextId, clip.id + 1)
                }
                doc.tracks.add(track)
            }
            if (doc.tracks.isEmpty()) doc.tracks.add(StudioTrack(doc.nextId++, "Desenho 1"))
            doc.selectedTrack = root.optInt("selectedTrack", 0).coerceIn(0, doc.tracks.lastIndex)
            doc.selectedClipId = root.optLong("selectedClipId", -1L)
            if (doc.selectedClipId == -1L || doc.tracks.none { t -> t.clips.any { it.id == doc.selectedClipId } }) {
                doc.selectedClipId = doc.tracks.firstNotNullOfOrNull { it.clips.firstOrNull()?.id } ?: -1L
            }
            val selected = root.optJSONArray("selectedIds") ?: JSONArray()
            for (i in 0 until selected.length()) doc.selectedIds.add(selected.optLong(i))
            frameSequence.restore(frameSheets, legacyFrameSlots, doc.selectedClipId)
            // Remove old automatically-created trailing slots from the timeline.
            doc.tracks.flatMap { it.clips }.forEach { clip ->
                if (clip.kind == ClipKind.FLIPBOOK) {
                    val storedFrames = frameSequence.clipDuration(clip.id)
                    val vectorFrames = (clip.frames.keys.maxOrNull()?.plus(1)) ?: 0
                    if (storedFrames > 0 && storedFrames < clip.duration) {
                        clip.duration = max(1, storedFrames.coerceAtLeast(vectorFrames))
                    }
                }
            }
            doc.duration = max(1, doc.tracks.flatMap { it.clips }
                .maxOfOrNull { it.start + it.duration } ?: 1)
            doc.currentFrame = doc.currentFrame.coerceIn(0, doc.duration - 1)
        } catch (_: Exception) { toast("Não foi possível abrir o projeto de animação") }
    }
    private fun btn(text: String, desc: String, run: () -> Unit) = TextView(this).apply {
        this.text = text; contentDescription = desc; gravity = Gravity.CENTER
        setTextColor(Color.rgb(239, 239, 237)); textSize = 11f; setPadding(dp(5), dp(3), dp(5), dp(3))
        background = ripple(bg(Color.rgb(53, 55, 57), 9), 0x22FFFFFF); setOnClickListener { run() }
    }
    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
    }
    private fun bg(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun lp(w: Int, h: Int) = LinearLayout.LayoutParams(dp(w), dp(h)).apply { setMargins(dp(2), dp(1), dp(2), dp(1)) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("timelineDockEdge", timelineDockEdge.name)
        outState.putInt("timelineFreeX", timelineFreeX)
        outState.putInt("timelineFreeY", timelineFreeY)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        if (playing) togglePlayback()
        saveNativeFrame()
        saveMesh()
        save()
        super.onPause()
    }
    override fun onDestroy() {
        handler.removeCallbacks(playback)
        runCatching { Native.clearAnimationPose() }
        runCatching { Native.meshClear() }
        runCatching { Native.studioHistoryClear() }
        frameThumbnails.values.forEach { if (!it.isRecycled) it.recycle() }
        frameThumbnails.clear()
        livePreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
        livePreviewBitmap = null
        if (::onionOverlay.isInitialized) onionOverlay.setLayers(emptyList(), null)
        onionFrameMaskBitmap?.let { if (!it.isRecycled) it.recycle() }
        onionFrameMaskBitmap = null
        super.onDestroy()
    }
}

private class StudioTimeline(
    ctx: Context,
    private val doc: StudioDocument,
    private val onSelect: (Int, StudioClip?, Int) -> Unit,
    private val onMultiSelect: (StudioClip) -> Unit,
    private val onTrackGutter: (Int, Int) -> Unit,
    private val thumbnailForFrame: (Long, Int) -> Bitmap?
) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var compactMode = false
    private val labelWidth get() = dp(if (compactMode) 42 else 54)
    private val rulerHeight get() = dp(if (compactMode) 16 else 18)
    private val rowHeight get() = dp(if (compactMode) 44 else 48)
    private var frameScale = 1f
    private val frameWidth get() = dp(((if (compactMode) 36f else 48f) * frameScale).roundToInt().coerceAtLeast(if (compactMode) 24 else 28))
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var scrubGesture = false
    private var lastScrubFrame = -1
    private var pinchStartSpan = 1f
    private var pinchStartScale = 1f
    private var pinchLastMidX = 0f
    private var pinchLastMidY = 0f
    private var lastTapTime = 0L

    fun setCompactMode(enabled: Boolean) {
        if (compactMode == enabled) return
        compactMode = enabled
        resizeForContent()
    }

    fun contentHeightPx(): Int = rulerHeight + doc.tracks.size * rowHeight

    fun resizeForContent() {
        val contentWidth = labelWidth + doc.duration * frameWidth
        val contentHeight = contentHeightPx()
        layoutParams = FrameLayout.LayoutParams(contentWidth, contentHeight)
        requestLayout()
        invalidate()
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas); canvas.drawColor(Color.rgb(29, 30, 31))
        p.style = Paint.Style.FILL; p.color = Color.rgb(42, 43, 44); canvas.drawRect(0f, 0f, width.toFloat(), rulerHeight.toFloat(), p)
        p.color = Color.rgb(172, 174, 176); p.textSize = dp(9).toFloat()
        for (f in 0 until doc.duration) {
            val x = labelWidth + f * frameWidth
            p.strokeWidth = dp(1).toFloat()
            p.color = Color.rgb(57, 59, 61)
            canvas.drawLine(x.toFloat(), rulerHeight.toFloat(), x.toFloat(), height.toFloat(), p)
            if (f % 5 == 0) {
                p.color = Color.rgb(178, 180, 181); p.style = Paint.Style.FILL
                canvas.drawText("${f + 1}", x + dp(3).toFloat(), dp(14).toFloat(), p)
            }
        }
        doc.tracks.forEachIndexed { index, track ->
            val top = rulerHeight + index * rowHeight
            p.color = if (index == doc.selectedTrack) Color.rgb(48, 50, 51) else Color.rgb(36, 37, 38)
            canvas.drawRect(0f, top.toFloat(), width.toFloat(), (top + rowHeight).toFloat(), p)
            p.color = if (index == doc.selectedTrack) Color.WHITE else Color.rgb(190, 192, 193)
            p.textSize = dp(9).toFloat()
            canvas.drawText(track.name.take(4), dp(5).toFloat(), (top + dp(27)).toFloat(), p)
            p.textSize = dp(12).toFloat()
            p.color = if (track.visible) Color.rgb(115, 205, 155) else Color.rgb(90, 94, 97)
            canvas.drawText(if (track.visible) "◉" else "○", dp(29).toFloat(), (top + dp(28)).toFloat(), p)
            p.textSize = dp(9).toFloat()
            p.color = if (track.locked) Color.rgb(245, 190, 95) else Color.rgb(115, 119, 122)
            canvas.drawText(if (track.locked) "L" else "U", dp(43).toFloat(), (top + dp(27)).toFloat(), p)
            track.clips.forEach { clip ->
                val left = labelWidth + clip.start * frameWidth
                val right = left + max(clip.duration, 1) * frameWidth
                p.color = if (doc.selectedIds.contains(clip.id)) Color.rgb(72, 76, 79) else Color.rgb(48, 51, 53)
                p.style = Paint.Style.FILL
                canvas.drawRoundRect(left.toFloat(), (top + dp(4)).toFloat(), right.toFloat(), (top + rowHeight - dp(4)).toFloat(), dp(4).toFloat(), dp(4).toFloat(), p)
                val docW = max(1, Native.docWidth()).toFloat()
                val docH = max(1, Native.docHeight()).toFloat()
                for (local in 0 until clip.duration.coerceAtMost(doc.duration - clip.start)) {
                    val frameX = labelWidth + (clip.start + local) * frameWidth
                    val tile = RectF(frameX + dp(1).toFloat(), (top + dp(4)).toFloat(),
                        frameX + frameWidth - dp(1).toFloat(), (top + rowHeight - dp(4)).toFloat())
                    val isCurrent = clip.id == doc.selectedClipId && local == doc.currentFrame - clip.start
                    p.color = if (isCurrent) Color.rgb(244, 244, 242) else Color.rgb(220, 222, 222)
                    canvas.drawRoundRect(tile, dp(3).toFloat(), dp(3).toFloat(), p)
                    val preview = thumbnailForFrame(clip.id, local)
                    if (preview != null && !preview.isRecycled) {
                        canvas.save()
                        canvas.clipRect(tile)
                        canvas.drawBitmap(preview, null, tile, p)
                        canvas.restore()
                        p.style = Paint.Style.STROKE
                        p.strokeWidth = dp(0.8f).toFloat()
                        p.color = if (isCurrent) Color.rgb(245, 83, 112) else Color.rgb(150, 153, 155)
                        canvas.drawRoundRect(tile, dp(3).toFloat(), dp(3).toFloat(), p)
                        p.style = Paint.Style.FILL
                    } else {
                        val strokes = clip.frames[local]
                        if (!strokes.isNullOrEmpty()) {
                            canvas.save()
                            canvas.clipRect(tile)
                            strokes.forEach { stroke ->
                                if (stroke.points.size >= 2) {
                                    p.color = stroke.color
                                    p.strokeWidth = max(dp(1).toFloat(), stroke.width * min(tile.width() / docW, tile.height() / docH))
                                    p.strokeCap = Paint.Cap.ROUND
                                    p.strokeJoin = Paint.Join.ROUND
                                    p.style = Paint.Style.STROKE
                                    val path = Path()
                                    stroke.points.forEachIndexed { index, point ->
                                        val px = tile.left + point.x / docW * tile.width()
                                        val py = tile.top + point.y / docH * tile.height()
                                        if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
                                    }
                                    canvas.drawPath(path, p)
                                    p.style = Paint.Style.FILL
                                }
                            }
                            canvas.restore()
                        }
                    }
                }
                clip.keys.forEach { key ->
                    val kx = labelWidth + (clip.start + key.frame) * frameWidth + frameWidth / 2
                    val ky = top + rowHeight - dp(3)
                    p.color = Color.rgb(235, 235, 230)
                    val path = Path().apply {
                        moveTo(kx.toFloat(), (ky - dp(4)).toFloat())
                        lineTo((kx + dp(4)).toFloat(), ky.toFloat())
                        lineTo(kx.toFloat(), (ky + dp(4)).toFloat())
                        lineTo((kx - dp(4)).toFloat(), ky.toFloat())
                        close()
                    }
                    canvas.drawPath(path, p)
                }
            }
        }
        val playX = labelWidth + doc.currentFrame * frameWidth
        p.color = Color.rgb(225, 225, 222); p.strokeWidth = dp(1).toFloat(); canvas.drawLine(playX.toFloat(), 0f, playX.toFloat(), height.toFloat(), p)
        p.style = Paint.Style.FILL; canvas.drawCircle(playX.toFloat(), dp(4).toFloat(), dp(4).toFloat(), p)
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val horizontal = parent as? HorizontalScrollView
        val vertical = parent?.parent as? ScrollView
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downTime = e.eventTime
                downX = e.x
                downY = e.y
                moved = false
                scrubGesture = downX >= labelWidth
                lastScrubFrame = -1
                if (scrubGesture) parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount >= 2) {
                    val dx = e.getX(0) - e.getX(1)
                    val dy = e.getY(0) - e.getY(1)
                    pinchStartSpan = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                    pinchStartScale = frameScale
                    pinchLastMidX = (e.getX(0) + e.getX(1)) * 0.5f
                    pinchLastMidY = (e.getY(0) + e.getY(1)) * 0.5f
                    moved = true
                    scrubGesture = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2) {
                    val dx = e.getX(0) - e.getX(1)
                    val dy = e.getY(0) - e.getY(1)
                    val span = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                    val midX = (e.getX(0) + e.getX(1)) * 0.5f
                    val midY = (e.getY(0) + e.getY(1)) * 0.5f
                    val panX = (midX - pinchLastMidX).roundToInt()
                    val panY = (midY - pinchLastMidY).roundToInt()
                    horizontal?.scrollBy(-panX, 0)
                    vertical?.scrollBy(0, -panY)
                    pinchLastMidX = midX
                    pinchLastMidY = midY
                    val nextScale = (pinchStartScale * span / pinchStartSpan).coerceIn(0.55f, 2.4f)
                    if (kotlin.math.abs(nextScale - frameScale) > 0.015f) {
                        frameScale = nextScale
                        resizeForContent()
                    }
                    return true
                }
                if (kotlin.math.abs(e.x - downX) > dp(7) || kotlin.math.abs(e.y - downY) > dp(7)) moved = true
                if (scrubGesture) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val viewportX = e.x - (horizontal?.scrollX ?: 0)
                    val edge = dp(28)
                    if (horizontal != null && viewportX < edge) {
                        horizontal.scrollBy(-max(dp(4).toFloat(), (edge - viewportX) / 2f).roundToInt(), 0)
                    } else if (horizontal != null && viewportX > horizontal.width - edge) {
                        horizontal.scrollBy(max(dp(4).toFloat(), (viewportX - horizontal.width + edge) / 2f).roundToInt(), 0)
                    }
                    val contentX = viewportX + (horizontal?.scrollX ?: 0)
                    val contentY = e.y
                    val trackIndex = ((contentY - rulerHeight) / rowHeight).toInt().coerceIn(0, doc.tracks.lastIndex)
                    val frame = ((contentX - labelWidth) / frameWidth).roundToInt().coerceIn(0, doc.duration - 1)
                    if (frame != lastScrubFrame) {
                        lastScrubFrame = frame
                        val track = doc.tracks[trackIndex]
                        val clip = track.clips.lastOrNull { frame >= it.start && frame < it.start + it.duration }
                        onSelect(trackIndex, clip, frame)
                    }
                    return true
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (moved) return true
                if (e.eventTime - lastTapTime < 320L) {
                    frameScale = (frameScale * 1.22f).coerceAtMost(2.4f)
                    resizeForContent()
                    lastTapTime = 0L
                    return true
                }
                lastTapTime = e.eventTime
                val trackIndex = ((e.y - rulerHeight) / rowHeight).toInt().coerceIn(0, doc.tracks.lastIndex)
                if (e.x < labelWidth) {
                    val action = when {
                        e.x < dp(20) -> 0
                        e.x < dp(31) -> 1
                        else -> 2
                    }
                    onTrackGutter(trackIndex, action)
                    return true
                }
                val frame = ((e.x - labelWidth) / frameWidth).roundToInt().coerceIn(0, doc.duration - 1)
                val track = doc.tracks[trackIndex]
                val clip = track.clips.lastOrNull { frame >= it.start && frame < it.start + it.duration }
                if (e.eventTime - downTime > 500 && clip != null) onMultiSelect(clip) else onSelect(trackIndex, clip, frame)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                scrubGesture = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
}
