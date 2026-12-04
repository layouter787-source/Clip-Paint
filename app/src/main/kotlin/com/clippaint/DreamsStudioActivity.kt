package com.clippaint

import android.app.Activity
import android.app.AlertDialog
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
private enum class StudioTool { DRAW, ERASE, SELECT }
private enum class ClipKind { DRAWING, FLIPBOOK, TEXT }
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
    var duration = 96
    var selectedTrack = 0
    var selectedClipId = -1L
    var onion = true
    var nextId = 2L
    val selectedIds = mutableSetOf<Long>()
    val selectedClip: StudioClip? get() = tracks.flatMap { it.clips }.firstOrNull { it.id == selectedClipId }
    val activeTrack: StudioTrack get() = tracks.getOrNull(selectedTrack) ?: tracks.first()
    fun addTrack() { tracks.add(0, StudioTrack(nextId++, "Faixa ${tracks.size + 1}")); selectedTrack = 0; selectedClipId = -1L }
    fun addClip(kind: ClipKind) {
        val clip = StudioClip(nextId++, when (kind) { ClipKind.FLIPBOOK -> "Flipbook"; ClipKind.DRAWING -> "Desenho"; ClipKind.TEXT -> "Texto" }, kind, currentFrame, if (kind == ClipKind.FLIPBOOK) 24 else duration - currentFrame)
        clip.syncNativeState()
        activeTrack.clips.add(clip); selectedClipId = clip.id
    }
    fun localFrame(clip: StudioClip) = (currentFrame - clip.start).coerceIn(0, max(0, clip.duration - 1))
}

class DreamsStudioActivity : Activity() {
    private val doc = StudioDocument()
    private lateinit var stage: StudioStage
    private lateinit var drawingCanvas: CanvasView
    private lateinit var sourceProject: Project
    private var nativeFrame = -1
    private val frameExposureFiles = java.util.TreeMap<Int, String>()
    private var nativeFrameRevision = -1L
    private var loadedNativeFramePath: String? = null
    private var timelineLayoutDuration = -1
    private var timelineLayoutTrackCount = -1
    private lateinit var timeline: StudioTimeline
    private lateinit var timelineScroll: HorizontalScrollView
    private lateinit var status: TextView
    private val modeButtons = mutableMapOf<StudioMode, TextView>()
    private var mode = StudioMode.COMPOSE
    private var tool = StudioTool.DRAW
    private var panMode = false
    private var playing = false
    private var brushColor = Color.BLACK
    private var brushSize = 4f
    private var meshModel = MeshModel()
    private lateinit var meshOverlay: MeshOverlayView
    private var meshTargetKey = ""
    private var meshVisible = false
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
        val projectId = intent.getStringExtra("id")
        sourceProject = projectId?.let { ProjectStore.load(this, it) } ?: run { finish(); return }
        EditorActivity.ensureNative(this)
        Native.animationClearAll()
        load()
        indexNativeFrameFiles()
        buildUi()
    }

    private fun buildUi() {
        window.statusBarColor = Color.rgb(28, 29, 30)
        window.navigationBarColor = Color.rgb(28, 29, 30)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(28, 29, 30)) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(5), dp(10), dp(5)); setBackgroundColor(Color.rgb(35, 36, 37)) }
        top.addView(btn("‹", "Voltar") { finish() }, lp(42, 42))
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        heading.addView(label("CLIP PAINT", 11f, Color.WHITE, true))
        heading.addView(label("STUDIO", 9f, Color.rgb(165, 167, 169), true))
        top.addView(heading, LinearLayout.LayoutParams(0, dp(42), 1f))
        top.addView(btn("↶", "Desfazer último comando da timeline ou do desenho") { undoAll() }, lp(38, 42))
        top.addView(btn("↷", "Refazer último comando da timeline ou do desenho") { redoAll() }, lp(38, 42))
        top.addView(btn("Guardar", "Guardar projeto") { if (save()) toast("Projeto guardado") }, lp(68, 42))
        root.addView(top)

        stage = StudioStage(this, doc).apply { visibility = View.GONE }
        val stageContainer = FrameLayout(this)
        drawingCanvas = CanvasView(this)
        drawingCanvas.onTouchStart = {
            if (playing) togglePlayback()
        }
        stageContainer.addView(drawingCanvas, FrameLayout.LayoutParams(-1, -1))
        meshOverlay = MeshOverlayView(this, meshModel, { applyMeshDeformation() }, { saveMesh() })
        stageContainer.addView(meshOverlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(stageContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        status = label("", 10f, Color.rgb(175, 177, 178))
        status.setPadding(dp(12), dp(5), dp(12), dp(5))
        root.addView(status)

        val tools = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(7), dp(4), dp(7), dp(4)); setBackgroundColor(Color.rgb(35, 36, 37)) }
        tools.addView(btn("Pincel", "Desenhar no canvas original") { tool = StudioTool.DRAW; Native.setTool(0); refresh() }, lp(62, 38))
        tools.addView(btn("Apagar", "Borracha") { tool = StudioTool.ERASE; Native.setTool(1); refresh() }, lp(62, 38))
        tools.addView(btn("Mover", "Selecionar e mover conteúdo") { tool = StudioTool.SELECT; Native.setTool(3); refresh() }, lp(58, 38))
        tools.addView(btn(if (panMode) "Pan ✓" else "Pan", "Alternar deslocamento com um dedo; a caneta continua a desenhar") {
            panMode = !panMode
            Native.setFlag(2, !panMode)
            refresh()
        }, lp(52, 38))
        tools.addView(btn("Cor", "Alterar cor") { cycleColor(); refresh() }, lp(44, 38))
        tools.addView(btn("Tamanho", "Alterar tamanho do pincel") { brushSize = if (brushSize < 5f) 8f else if (brushSize < 10f) 14f else 4f; refresh() }, lp(66, 38))
        tools.addView(btn("Malha", "Ferramentas de malha triangular e deformação") { showMeshMenu() }, lp(58, 38))
        tools.addView(btn(if (doc.onion) "Onion ✓" else "Onion", "Alternar desenhos fantasma") { doc.onion = !doc.onion; refresh() }, lp(72, 38))
        tools.addView(btn("＋", "Adicionar conteúdo") { showCreateMenu() }, lp(42, 38))
        tools.addView(btn("Key", "Criar quadro-chave") { addKeyframe() }, lp(48, 38))
        tools.addView(btn("FPS ${doc.fps}", "Alterar quadros por segundo") { doc.fps = when (doc.fps) { 8 -> 12; 12 -> 24; else -> 8 }; refresh() }, lp(58, 38))
        root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tools) })

        val modes = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(5), dp(8), dp(5)); setBackgroundColor(Color.rgb(39, 40, 41)) }
        StudioMode.values().forEach { m ->
            val b = btn(m.title, "Modo ${m.title}") { mode = m; refresh() }
            modeButtons[m] = b
            modes.addView(b, LinearLayout.LayoutParams(0, dp(38), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        root.addView(modes)

        val timelineHead = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(3), dp(10), dp(3)); setBackgroundColor(Color.rgb(35, 36, 37)) }
        timelineHead.addView(label("TIMELINE", 10f, Color.rgb(205, 206, 207), true), LinearLayout.LayoutParams(0, dp(32), 1f))
        timelineHead.addView(btn("＋ Faixa", "Adicionar faixa") { doc.addTrack(); commitStudioHistory(); refresh() }, lp(72, 32))
        timelineHead.addView(btn("−", "Remover faixa selecionada") { removeTrack(); refresh() }, lp(36, 32))
        timelineHead.addView(btn(if (playing) "Ⅱ" else "▶", "Reproduzir ou pausar") { togglePlayback() }, lp(40, 32))
        timelineHead.addView(btn("＋ Frame", "Adicionar frame ao flipbook") { addFrame() }, lp(68, 32))
        timelineHead.addView(btn("Duplicar", "Duplicar frame atual") { duplicateFrame() }, lp(62, 32))
        timelineHead.addView(btn("−", "Eliminar frame atual") { deleteFrame() }, lp(34, 32))
        timelineHead.addView(btn("‹", "Frame anterior") { doc.currentFrame = (doc.currentFrame - 1).coerceAtLeast(0); refresh() }, lp(34, 32))
        timelineHead.addView(btn("›", "Próximo frame") { doc.currentFrame = (doc.currentFrame + 1).coerceAtMost(doc.duration - 1); refresh() }, lp(34, 32))
        root.addView(timelineHead)

        timelineScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = true }
        timeline = StudioTimeline(this, doc, { track, clip, frame ->
            doc.selectedTrack = track
            doc.selectedClipId = clip?.id ?: -1L
            doc.currentFrame = frame.coerceIn(0, doc.duration - 1)
            refresh()
        }, { clip ->
            if (doc.selectedIds.contains(clip.id)) doc.selectedIds.remove(clip.id) else doc.selectedIds.add(clip.id)
            refresh()
        })
        timelineScroll.addView(timeline)
        root.addView(ScrollView(this).apply {
            isFillViewport = false
            addView(timelineScroll, FrameLayout.LayoutParams(-1, dp(190)))
        }, LinearLayout.LayoutParams(-1, dp(190)))
        setContentView(root)
        ensureClip()
        Native.studioHistoryReset(studioSnapshot())
        refresh()
    }

    private fun ensureClip() { if (doc.selectedClip == null) doc.addClip(ClipKind.FLIPBOOK) }
    private fun showCreateMenu() {
        val options = arrayOf("Flipbook (quadro a quadro)", "Desenho", "Texto", "Faixa")
        AlertDialog.Builder(this).setTitle("Adicionar conteúdo").setItems(options) { _, which ->
            when (which) {
                0 -> { doc.addClip(ClipKind.FLIPBOOK); tool = StudioTool.DRAW }
                1 -> { doc.addClip(ClipKind.DRAWING); tool = StudioTool.DRAW }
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
        if (clip == null || clip.kind != ClipKind.FLIPBOOK) { toast("Seleciona um Flipbook"); return }
        val insert = doc.localFrame(clip) + 1
        clip.frames.toList().sortedByDescending { it.first }.forEach { (index, strokes) ->
            if (index >= insert) { clip.frames.remove(index); clip.frames[index + 1] = strokes }
        }
        clip.duration += 1
        doc.duration = max(doc.duration, clip.start + clip.duration)
        doc.currentFrame = clip.start + insert
        commitStudioHistory()
        refresh()
    }
    private fun duplicateFrame() {
        val clip = doc.selectedClip
        if (clip == null || clip.kind != ClipKind.FLIPBOOK) { toast("Seleciona um Flipbook"); return }
        val local = doc.localFrame(clip)
        val copy = clip.frames[local]?.map { StudioStroke(it.color, it.width, it.points.toMutableList()) }?.toMutableList() ?: mutableListOf()
        val insert = local + 1
        clip.frames.toList().sortedByDescending { it.first }.forEach { (index, strokes) ->
            if (index >= insert) { clip.frames.remove(index); clip.frames[index + 1] = strokes }
        }
        clip.frames[insert] = copy
        clip.duration += 1
        doc.duration = max(doc.duration, clip.start + clip.duration)
        doc.currentFrame = clip.start + insert
        commitStudioHistory()
        refresh()
    }
    private fun deleteFrame() {
        val clip = doc.selectedClip
        if (clip == null || clip.kind != ClipKind.FLIPBOOK) { toast("Seleciona um Flipbook"); return }
        if (clip.duration <= 1) { toast("O Flipbook precisa de pelo menos um frame"); return }
        val local = doc.localFrame(clip)
        clip.frames.remove(local)
        clip.frames.toList().sortedBy { it.first }.forEach { (index, strokes) ->
            if (index > local) { clip.frames.remove(index); clip.frames[index - 1] = strokes }
        }
        clip.duration -= 1
        doc.currentFrame = (clip.start + local - 1).coerceAtLeast(clip.start)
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
    private fun cycleColor() {
        val colors = intArrayOf(Color.BLACK, Color.WHITE, Color.rgb(110, 110, 110), Color.rgb(170, 70, 55), Color.rgb(70, 110, 95))
        brushColor = colors[(colors.indexOf(brushColor) + 1).mod(colors.size)]
        if (::drawingCanvas.isInitialized) Native.setColor(brushColor)
    }

    private fun nativeFrameFile(frame: Int): File {
        if (frame <= 0) return sourceProject.cpd(this)
        val dir = File(sourceProject.dir(this), "animation/frames")
        return File(dir, "frame_%04d.cpd".format(frame + 1))
    }

    /**
     * Untouched timeline frames inherit the most recent saved drawing (exposure).
     * We only create a new .cpd file after the user actually changes that frame.
     */
    private fun indexNativeFrameFiles() {
        frameExposureFiles.clear()
        val base = nativeFrameFile(0)
        if (base.isFile) frameExposureFiles[0] = base.absolutePath
        val directory = File(sourceProject.dir(this), "animation/frames")
        val pattern = Regex("""frame_(\d{4})\.cpd""")
        directory.listFiles()?.forEach { file ->
            val match = pattern.matchEntire(file.name) ?: return@forEach
            val frame = match.groupValues[1].toIntOrNull()?.minus(1) ?: return@forEach
            if (frame > 0 && file.isFile) frameExposureFiles[frame] = file.absolutePath
        }
    }

    private fun resolveNativeFrameSource(frame: Int): File {
        val exposure = frameExposureFiles.floorEntry(frame)?.value
        return if (exposure != null) File(exposure) else nativeFrameFile(0)
    }

    private fun saveNativeFrame(): Boolean {
        if (nativeFrame < 0 || !::sourceProject.isInitialized) return true
        val currentRevision = runCatching { Native.docContentRevision() }.getOrDefault(-1L)
        if (currentRevision < 0L) return false
        if (currentRevision == nativeFrameRevision) return true

        val target = nativeFrameFile(nativeFrame)
        target.parentFile?.mkdirs()
        val path = target.absolutePath
        val saved = runCatching { Native.saveProject(path) }.getOrDefault(false)
        if (!saved) return false
        nativeFrameRevision = runCatching { Native.docContentRevision() }.getOrDefault(currentRevision)
        loadedNativeFramePath = path
        frameExposureFiles[nativeFrame] = path
        if (nativeFrame == 0) {
            runCatching {
                Native.saveThumbnail(sourceProject.thumb(this).absolutePath, 512)
                sourceProject.modified = System.currentTimeMillis()
                ProjectStore.save(this, sourceProject)
            }
        }
        return true
    }

    private fun openNativeFrame(frame: Int) {
        if (!::sourceProject.isInitialized || nativeFrame == frame) return
        if (nativeFrame >= 0 && !saveNativeFrame()) {
            toast("Não foi possível guardar o frame atual; a troca foi cancelada.")
            return
        }

        val source = resolveNativeFrameSource(frame)
        val sourcePath = source.absolutePath
        val sourceChanged = loadedNativeFramePath != sourcePath
        if (sourceChanged) {
            val firstFrame = nativeFrame < 0
            val opened = runCatching {
                if (firstFrame) {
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
            if (nativeFrame < 0) {
                Native.setMargins(0f, 0f)
                Native.fitView()
            }
        }
        nativeFrame = frame
        nativeFrameRevision = Native.docContentRevision()
        Native.setTool(when (tool) { StudioTool.DRAW -> 0; StudioTool.ERASE -> 1; StudioTool.SELECT -> 3 })
        Native.setColor(brushColor)
        Native.setBrushValue(false, 0, brushSize)
        if (sourceChanged) Native.requestRender()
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
        if (::drawingCanvas.isInitialized && nativeFrame != doc.currentFrame) openNativeFrame(doc.currentFrame)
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
        if (::stage.isInitialized) {
            stage.mode = mode; stage.tool = tool; stage.onion = doc.onion
            stage.color = brushColor; stage.size = brushSize; stage.invalidate()
        }
        if (::drawingCanvas.isInitialized && !playing) {
            Native.setColor(brushColor)
            Native.setBrushValue(false, 0, brushSize)
            Native.requestRender()
        }
        if (::timeline.isInitialized) {
            if (timelineLayoutDuration != doc.duration || timelineLayoutTrackCount != doc.tracks.size) {
                val timelineHeight = max(190, 25 + doc.tracks.size * 52)
                timelineScroll.layoutParams = FrameLayout.LayoutParams(-1, dp(timelineHeight))
                timeline.layoutParams = FrameLayout.LayoutParams(dp(92 + doc.duration * 7), dp(timelineHeight))
                timelineLayoutDuration = doc.duration
                timelineLayoutTrackCount = doc.tracks.size
            }
            timeline.invalidate()
        }
        if (::status.isInitialized) status.text = "${mode.title}   •   Frame ${doc.currentFrame + 1}/${doc.duration}   •   ${doc.fps} FPS   •   ${doc.tracks.size} faixas"
        if (!playing) modeButtons.forEach { (m, b) -> b.background = ripple(bg(if (m == mode) Color.rgb(88, 91, 94) else Color.rgb(52, 54, 56), 9)) }
    }


    // ---------------------------------------------------------------- malha triangular

    private fun meshFile(key: String): File {
        val dir = File(sourceProject.dir(this), "animation/meshes").apply { mkdirs() }
        return File(dir, "mesh_$key.json")
    }

    private fun syncMeshForCurrentTarget() {
        val key = "${doc.currentFrame}_${Native.activeLayer()}"
        if (key == meshTargetKey) return
        saveMesh()
        meshModel = MeshModel()
        val file = meshFile(key)
        if (file.exists()) {
            runCatching { meshModel = MeshModel.fromJson(JSONObject(file.readText())) }
                .onFailure { toast("Não foi possível carregar a malha deste frame") }
        }
        meshTargetKey = key
        meshOverlay.model = meshModel
    }

    private fun saveMesh() {
        if (meshTargetKey.isBlank() || !::sourceProject.isInitialized) return
        runCatching {
            val file = meshFile(meshTargetKey)
            if (meshModel.rest.isEmpty()) {
                if (file.exists()) file.delete()
            } else {
                file.writeText(meshModel.toJson().toString())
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
            file.parentFile?.mkdirs()
            file.writeText(snapshot)
            Native.animationClearAll()
            load()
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
        Native.requestRender()
        refresh()
    }

    private fun save(): Boolean {
        if (!saveNativeFrame()) {
            toast("Não foi possível guardar o desenho atual.")
            return false
        }
        return try {
            val dir = File(sourceProject.dir(this), "animation").apply { mkdirs() }
            File(dir, "clip_paint_studio.json").writeText(studioSnapshot())
            true
        } catch (e: Exception) {
            toast("Erro ao guardar: ${e.message}")
            false
        }
    }
    private fun load() {
        try {
            val file = File(File(sourceProject.dir(this), "animation"), "clip_paint_studio.json")
            if (!file.exists()) return
            val root = JSONObject(file.readText())
            doc.fps = root.optInt("fps", 12).coerceIn(1, 60)
            doc.duration = root.optInt("duration", 96).coerceIn(1, 2000)
            doc.currentFrame = root.optInt("currentFrame", 0).coerceIn(0, doc.duration - 1)
            doc.selectedTrack = 0
            doc.selectedClipId = -1L
            doc.selectedIds.clear()
            doc.nextId = root.optLong("nextId", 2L).coerceAtLeast(2L)
            doc.onion = root.optBoolean("onion", true)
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
        runCatching { Native.studioHistoryClear() }
        super.onDestroy()
    }
}

private class StudioStage(ctx: Context, private val doc: StudioDocument) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val board = RectF()
    private var activeStroke: StudioStroke? = null
    private var downX = 0f; private var downY = 0f
    private var initialPose = StudioPose(0f, 0f, 1f, 0f, 1f)
    private var dragging = false
    var mode = StudioMode.COMPOSE
    var tool = StudioTool.DRAW
    var onion = true
    var color = Color.BLACK
    var size = 4f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(44, 45, 46))
        val aspect = 16f / 9f
        var w = width * .88f; var h = w / aspect
        if (h > height * .88f) { h = height * .88f; w = h * aspect }
        board.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        p.style = Paint.Style.FILL; p.color = Color.WHITE; p.alpha = 255; canvas.drawRect(board, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.rgb(175, 177, 178); canvas.drawRect(board, p)
        doc.tracks.asReversed().filter { it.visible }.forEach { track ->
            track.clips.forEach clipLoop@ { clip ->
                if (doc.currentFrame < clip.start || doc.currentFrame >= clip.start + clip.duration) return@clipLoop
                drawClip(canvas, clip, doc.localFrame(clip), 255)
            }
        }
        p.style = Paint.Style.FILL; p.color = Color.rgb(75, 77, 79); p.textSize = dp(10).toFloat()
        canvas.drawText("PALCO  •  ${mode.title}", board.left + dp(8), board.top - dp(7), p)
    }
    private fun drawClip(canvas: Canvas, clip: StudioClip, local: Int, alpha: Int) {
        val pose = clip.poseAt(local)
        val save = canvas.save()
        canvas.translate(board.centerX() + pose.x * board.width(), board.centerY() + pose.y * board.height())
        canvas.rotate(pose.rotation); canvas.scale(pose.scale, pose.scale); canvas.translate(-board.centerX(), -board.centerY())
        val opacity = (pose.opacity.coerceIn(0f, 1f) * alpha).roundToInt()
        if (clip.kind == ClipKind.TEXT) {
            p.style = Paint.Style.FILL; p.color = Color.BLACK; p.alpha = opacity; p.textSize = board.height() * .09f
            canvas.drawText(clip.text, board.left + board.width() * .1f, board.centerY(), p)
        } else {
            if (onion && clip.kind == ClipKind.FLIPBOOK && local > 0) clip.frames[local - 1]?.forEach { drawStroke(canvas, it, 38) }
            if (onion && clip.kind == ClipKind.FLIPBOOK) clip.frames[local + 1]?.forEach { drawStroke(canvas, it, 22) }
            clip.frames[if (clip.kind == ClipKind.DRAWING) 0 else local]?.forEach { drawStroke(canvas, it, opacity) }
        }
        canvas.restoreToCount(save); p.alpha = 255
    }
    private fun drawStroke(canvas: Canvas, stroke: StudioStroke, alpha: Int) {
        if (stroke.points.isEmpty()) return
        p.style = Paint.Style.STROKE; p.color = stroke.color; p.alpha = alpha
        p.strokeWidth = stroke.width * resources.displayMetrics.density
        val path = Path()
        path.moveTo(board.left + stroke.points[0].x * board.width(), board.top + stroke.points[0].y * board.height())
        for (i in 1 until stroke.points.size) path.lineTo(board.left + stroke.points[i].x * board.width(), board.top + stroke.points[i].y * board.height())
        if (stroke.points.size == 1) canvas.drawCircle(board.left + stroke.points[0].x * board.width(), board.top + stroke.points[0].y * board.height(), p.strokeWidth / 2, p) else canvas.drawPath(path, p)
        p.alpha = 255
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val nx = ((e.x - board.left) / board.width()).coerceIn(0f, 1f)
        val ny = ((e.y - board.top) / board.height()).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!board.contains(e.x, e.y)) return false
                val clip = doc.selectedClip
                if (tool == StudioTool.DRAW) {
                    if (clip == null || clip.kind == ClipKind.TEXT || doc.activeTrack.locked) return false
                    val local = doc.localFrame(clip); val frame = if (clip.kind == ClipKind.DRAWING) 0 else local
                    val strokes = clip.frames.getOrPut(frame) { mutableListOf() }
                    activeStroke = StudioStroke(color, size).also { it.points.add(StudioPoint(nx, ny)); strokes.add(it) }
                } else if (tool == StudioTool.ERASE) {
                    if (clip != null) {
                        val local = doc.localFrame(clip); val strokes = clip.frames[if (clip.kind == ClipKind.DRAWING) 0 else local]
                        val hit = strokes?.indexOfLast { s -> s.points.any { hypot((it.x - nx).toDouble(), (it.y - ny).toDouble()) < .045 } } ?: -1
                        if (hit >= 0) strokes?.removeAt(hit)
                    }
                } else if (clip != null) {
                    val pose = clip.poseAt(doc.localFrame(clip)); initialPose = pose
                    downX = e.x; downY = e.y; dragging = true
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                val clip = doc.selectedClip
                if (activeStroke != null) activeStroke?.points?.add(StudioPoint(nx, ny))
                else if (dragging && clip != null) {
                    val local = doc.localFrame(clip)
                    val pose = initialPose.copy(x = initialPose.x + (e.x - downX) / board.width(), y = initialPose.y + (e.y - downY) / board.height())
                    if (mode == StudioMode.PERFORM || mode == StudioMode.KEYFRAME) {
                        clip.setKey(StudioKey(local, pose.x, pose.y, pose.scale, pose.rotation, pose.opacity))
                    } else {
                        clip.baseX = pose.x; clip.baseY = pose.y
                        clip.syncNativeBasePose()
                    }
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { activeStroke = null; dragging = false; invalidate(); return true }
        }
        return true
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
}

private class StudioTimeline(ctx: Context, private val doc: StudioDocument, private val onSelect: (Int, StudioClip?, Int) -> Unit, private val onMultiSelect: (StudioClip) -> Unit) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelWidth get() = dp(88)
    private val rulerHeight get() = dp(25)
    private val rowHeight get() = dp(52)
    private val frameWidth get() = dp(7)
    private var downTime = 0L
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas); canvas.drawColor(Color.rgb(29, 30, 31))
        p.style = Paint.Style.FILL; p.color = Color.rgb(42, 43, 44); canvas.drawRect(0f, 0f, width.toFloat(), rulerHeight.toFloat(), p)
        p.color = Color.rgb(172, 174, 176); p.textSize = dp(9).toFloat()
        for (f in 0..doc.duration step 12) {
            val x = labelWidth + f * frameWidth
            p.strokeWidth = dp(1).toFloat(); p.color = Color.rgb(73, 75, 77); canvas.drawLine(x.toFloat(), rulerHeight.toFloat(), x.toFloat(), height.toFloat(), p)
            p.color = Color.rgb(178, 180, 181); p.style = Paint.Style.FILL; canvas.drawText("${f / doc.fps}s", x + dp(2).toFloat(), dp(15).toFloat(), p)
        }
        doc.tracks.forEachIndexed { index, track ->
            val top = rulerHeight + index * rowHeight
            p.color = if (index == doc.selectedTrack) Color.rgb(48, 50, 51) else Color.rgb(36, 37, 38)
            canvas.drawRect(0f, top.toFloat(), width.toFloat(), (top + rowHeight).toFloat(), p)
            p.color = Color.rgb(190, 192, 193); p.textSize = dp(10).toFloat(); canvas.drawText(track.name.take(12), dp(8).toFloat(), (top + dp(29)).toFloat(), p)
            p.color = if (track.visible) Color.rgb(110, 114, 117) else Color.rgb(65, 67, 69); canvas.drawCircle(dp(75).toFloat(), (top + dp(25)).toFloat(), dp(3).toFloat(), p)
            track.clips.forEach { clip ->
                val left = labelWidth + clip.start * frameWidth; val right = left + max(clip.duration, 1) * frameWidth
                p.color = if (doc.selectedIds.contains(clip.id)) Color.rgb(150, 153, 155) else if (clip.id == doc.selectedClipId) Color.rgb(110, 115, 118) else Color.rgb(76, 80, 83)
                p.style = Paint.Style.FILL; canvas.drawRoundRect(left.toFloat(), (top + dp(7)).toFloat(), right.toFloat(), (top + rowHeight - dp(7)).toFloat(), dp(5).toFloat(), dp(5).toFloat(), p)
                p.color = Color.rgb(240, 240, 238); p.textSize = dp(9).toFloat(); canvas.drawText(clip.name.take(14), left + dp(5).toFloat(), (top + dp(28)).toFloat(), p)
                clip.keys.forEach { key ->
                    val kx = labelWidth + (clip.start + key.frame) * frameWidth; val ky = top + rowHeight / 2
                    p.color = Color.rgb(230, 230, 226)
                    val path = Path().apply { moveTo(kx.toFloat(), (ky - dp(5)).toFloat()); lineTo((kx + dp(5)).toFloat(), ky.toFloat()); lineTo(kx.toFloat(), (ky + dp(5)).toFloat()); lineTo((kx - dp(5)).toFloat(), ky.toFloat()); close() }
                    canvas.drawPath(path, p)
                }
            }
        }
        val playX = labelWidth + doc.currentFrame * frameWidth
        p.color = Color.rgb(225, 225, 222); p.strokeWidth = dp(1).toFloat(); canvas.drawLine(playX.toFloat(), 0f, playX.toFloat(), height.toFloat(), p)
        p.style = Paint.Style.FILL; canvas.drawCircle(playX.toFloat(), dp(4).toFloat(), dp(4).toFloat(), p)
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downTime = e.eventTime; return true }
            MotionEvent.ACTION_UP -> {
                val frame = ((e.x - labelWidth) / frameWidth).roundToInt().coerceIn(0, doc.duration - 1)
                val trackIndex = ((e.y - rulerHeight) / rowHeight).toInt().coerceIn(0, doc.tracks.lastIndex)
                val track = doc.tracks[trackIndex]
                val clip = track.clips.lastOrNull { frame >= it.start && frame < it.start + it.duration }
                if (e.eventTime - downTime > 500 && clip != null) onMultiSelect(clip) else onSelect(trackIndex, clip, frame)
                return true
            }
        }
        return true
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
}
