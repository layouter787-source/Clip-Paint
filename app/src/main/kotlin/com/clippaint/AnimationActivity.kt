package com.clippaint

import android.app.Activity
import android.graphics.*
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.*

/**
 * Workspace de animação 2D integrado ao Clip Paint.
 * Frame-by-frame guarda traços por frame; keyframes interpolam transformações;
 * bones fornecem um rig editável para poses e pré-visualização.
 */
class AnimationActivity : Activity() {
    private lateinit var stage: AnimationStage
    private lateinit var timeline: LinearLayout
    private lateinit var status: TextView
    private lateinit var modeRow: LinearLayout
    private var mode = AnimationMode.DRAW
    private val handler = Handler(Looper.getMainLooper())
    private var playing = false
    private var onionSkin = true
    private var fps = 12
    private val project = AnimationDocument()
    private val tick = object : Runnable {
        override fun run() {
            if (!playing) return
            project.currentFrame = (project.currentFrame + 1) % project.frameCount.coerceAtLeast(1)
            stage.invalidate()
            refreshTimeline()
            handler.postDelayed(this, (1000L / fps).coerceAtLeast(16L))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Animação"
        loadDocument()
        buildUi()
    }

    private fun buildUi() {
        // Layout inspirado no fluxo de trabalho de animação por tracks:
        // palco amplo, ferramentas discretas e timeline persistente na base.
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(28, 29, 30))
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
            setBackgroundColor(Color.rgb(35, 36, 37))
        }
        top.addView(action("‹", "Voltar") { finish() }, lp(42, 40))
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        heading.addView(TextView(this).apply {
            text = "CLIP PAINT"
            setTextColor(Color.rgb(238, 238, 235)); textSize = 12f
            setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
        })
        heading.addView(TextView(this).apply {
            text = "ANIMATION WORKSPACE"
            setTextColor(Color.rgb(164, 166, 168)); textSize = 9f; gravity = Gravity.CENTER
        })
        top.addView(heading, LinearLayout.LayoutParams(0, dp(40), 1f))
        top.addView(action("Salvar", "Guardar projeto") { saveDocument(); toast("Projeto guardado") }, lp(62, 40))
        root.addView(top)

        modeRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setBackgroundColor(Color.rgb(31, 32, 37))
        }
        root.addView(modeRow)

        stage = AnimationStage(this, project) { if (mode == AnimationMode.BONES) captureBonePose(); refreshStatus() }
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        status = TextView(this).apply {
            setTextColor(Color.rgb(178, 180, 181)); textSize = 10f
            setPadding(dp(12), dp(3), dp(12), dp(3))
            setBackgroundColor(Color.rgb(31, 32, 37))
        }
        root.addView(status)

        timeline = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            setBackgroundColor(Color.rgb(39, 40, 41))
        }
        val transport = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        transport.addView(action("＋", "Adicionar frame") { addFrame() }, lp(38, 36))
        transport.addView(action("−", "Eliminar frame atual") { deleteFrame() }, lp(38, 36))
        transport.addView(action("Limpar", "Apagar todos os traços do frame atual") { clearFrame() }, lp(58, 36))
        transport.addView(action("◀", "Frame anterior") { step(-1) }, lp(38, 36))
        transport.addView(action(if (playing) "Ⅱ" else "▶", "Reproduzir / pausar") { togglePlay() }, lp(42, 36))
        transport.addView(action("▶|", "Próximo frame") { step(1) }, lp(42, 36))
        transport.addView(action("Onion", "Alternar onion skin") {
            onionSkin = !onionSkin; stage.onionSkin = onionSkin; stage.invalidate(); refreshStatus()
        }, lp(56, 36))
        transport.addView(action("Key", "Criar keyframe de transformação e rig") { addKeyframe() }, lp(48, 36))
        transport.addView(action("Rig +", "Adicionar osso ao esqueleto") { addBone() }, lp(54, 36))
        transport.addView(action("X−", "Mover para esquerda") { adjustPose(dx = -.03f) }, lp(38, 36))
        transport.addView(action("X+", "Mover para direita") { adjustPose(dx = .03f) }, lp(38, 36))
        transport.addView(action("R−", "Rodar menos") { adjustPose(dr = -10f) }, lp(38, 36))
        transport.addView(action("R+", "Rodar mais") { adjustPose(dr = 10f) }, lp(38, 36))
        transport.addView(action("S−", "Diminuir escala") { adjustPose(ds = -.1f) }, lp(38, 36))
        transport.addView(action("S+", "Aumentar escala") { adjustPose(ds = .1f) }, lp(38, 36))
        transport.addView(action("Pincel", "Alternar espessura do pincel") { stage.nextBrushSize(); refreshStatus() }, lp(58, 36))
        transport.addView(action("Cor", "Alternar cor do traço") { stage.nextColor() }, lp(42, 36))
        transport.addView(action("FPS $fps", "Alterar velocidade") {
            fps = if (fps == 12) 24 else if (fps == 24) 8 else 12
            refreshStatus(); refreshTimeline()
        }, lp(54, 36))
        transport.addView(action("Exportar", "Exportar frames PNG em ZIP") { exportPngSequence() }, lp(66, 36))
        val transportScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(transport)
        }
        timeline.addView(transportScroll)

        val trackTitle = TextView(this).apply {
            text = "TIMELINE  /  FRAMES"
            setTextColor(Color.rgb(178, 180, 181)); textSize = 9f
            setPadding(dp(5), dp(5), dp(5), dp(3))
        }
        timeline.addView(trackTitle)
        val frameScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(timelineFrames())
        }
        timeline.addView(frameScroll)
        root.addView(timeline)
        setContentView(root)
        refreshModes()
        refreshTimeline()
        refreshStatus()
    }

    private fun timelineFrames(): LinearLayout {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        timeline.tag = row
        return row
    }

    private fun refreshTimeline() {
        val row = timeline.tag as? LinearLayout ?: return
        row.removeAllViews()
        for (i in 0 until project.frameCount) {
            val b = action(if (i == project.currentFrame) "●\n${i + 1}" else "□\n${i + 1}", "Selecionar frame ${i + 1}") {
                project.currentFrame = i; stage.invalidate(); refreshTimeline(); refreshStatus()
            }
            b.background = rounded(if (i == project.currentFrame) Color.rgb(92, 96, 100) else Color.rgb(57, 59, 61))
            row.addView(b, lp(58, 54))
        }
        row.addView(action("＋", "Novo frame no fim") { addFrame() }, lp(50, 54))
    }

    private fun refreshModes() {
        modeRow.removeAllViews()
        for (m in AnimationMode.values()) {
            val b = action(m.label, "Modo ${m.label}") {
                mode = m; stage.mode = m; refreshModes(); refreshStatus(); stage.invalidate()
            }
            b.background = rounded(if (mode == m) Color.rgb(92, 96, 100) else Color.rgb(55, 58, 65))
            modeRow.addView(b, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
    }

    private fun addFrame() {
        val copy = project.frames.getOrNull(project.currentFrame)?.deepCopy() ?: AnimationFrame()
        val insert = (project.currentFrame + 1).coerceAtMost(project.frames.size)
        project.frames.add(insert, copy)
        project.currentFrame = insert
        stage.invalidate(); refreshTimeline(); refreshStatus()
    }

    private fun clearFrame() {
        project.frames[project.currentFrame].strokes.clear()
        stage.invalidate(); refreshStatus()
        toast("Frame limpo")
    }

    private fun deleteFrame() {
        if (project.frameCount <= 1) { toast("O projeto precisa de pelo menos um frame"); return }
        project.frames.removeAt(project.currentFrame)
        project.keys.removeAll { it.frame == project.currentFrame }
        project.keys.replaceAll { k -> if (k.frame > project.currentFrame) k.copy(frame = k.frame - 1) else k }
        project.currentFrame = project.currentFrame.coerceAtMost(project.frameCount - 1)
        stage.invalidate(); refreshTimeline(); refreshStatus()
    }

    private fun exportPngSequence() {
        val oldFrame = project.currentFrame
        val oldOnion = stage.onionSkin
        try {
            val dir = File(getExternalFilesDir(null), "exports").apply { mkdirs() }
            val zipFile = File(dir, "clip_paint_frames.zip")
            stage.onionSkin = false
            ZipOutputStream(FileOutputStream(zipFile)).use { zip ->
                for (i in 0 until project.frameCount) {
                    project.currentFrame = i
                    val bitmap = Bitmap.createBitmap(stage.width.coerceAtLeast(1), stage.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    stage.draw(Canvas(bitmap))
                    zip.putNextEntry(ZipEntry("frame_%04d.png".format(i + 1)))
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)
                    zip.closeEntry()
                    bitmap.recycle()
                }
            }
            toast("Sequência PNG exportada: " + zipFile.absolutePath)
        } catch (e: Exception) {
            toast("Falha ao exportar PNG: " + (e.message ?: "erro desconhecido"))
        } finally {
            project.currentFrame = oldFrame
            stage.onionSkin = oldOnion
            stage.invalidate(); refreshTimeline(); refreshStatus()
        }
    }

    private fun step(delta: Int) {
        project.currentFrame = (project.currentFrame + delta).coerceIn(0, project.frameCount - 1)
        stage.invalidate(); refreshTimeline(); refreshStatus()
    }

    private fun addKeyframe() {
        val pose = project.poseAt(project.currentFrame)
        project.keys.removeAll { it.frame == project.currentFrame }
        project.keys.add(AnimationKey(project.currentFrame, pose.x, pose.y, pose.rotation, pose.scale))
        project.keys.sortBy { it.frame }
        project.boneKeys.removeAll { it.frame == project.currentFrame }
        captureBonePose()
        stage.invalidate(); toast("Keyframe de transformação e rig criado no frame ${project.currentFrame + 1}")
    }

    private fun adjustPose(dx: Float = 0f, dr: Float = 0f, ds: Float = 0f) {
        val p = project.poseAt(project.currentFrame)
        project.keys.removeAll { it.frame == project.currentFrame }
        project.keys.add(AnimationKey(project.currentFrame, p.x + dx, p.y, p.rotation + dr, (p.scale + ds).coerceIn(.2f, 4f)))
        project.keys.sortBy { it.frame }
        stage.invalidate(); refreshStatus()
    }

    private fun captureBonePose() {
        project.boneKeys.removeAll { it.frame == project.currentFrame }
        project.boneKeys.add(AnimationBoneKey(project.currentFrame, project.bones.map { it.copy(start=PointF(it.start.x,it.start.y),end=PointF(it.end.x,it.end.y)) }))
        project.boneKeys.sortBy { it.frame }
    }

    private fun addBone() {
        val last = project.bones.lastOrNull()?.end ?: PointF(.5f, .5f)
        val bone = AnimationBone("Bone ${project.bones.size + 1}", PointF(last.x, last.y), PointF((last.x + .12f).coerceAtMost(.95f), (last.y + .12f).coerceAtMost(.95f)))
        project.bones.add(bone)
        project.restBones.add(bone.copy(start=PointF(bone.start.x,bone.start.y),end=PointF(bone.end.x,bone.end.y)))
        mode = AnimationMode.BONES; stage.mode = mode; refreshModes(); stage.invalidate()
        toast("Articulação adicionada")
    }

    private fun togglePlay() {
        playing = !playing
        if (playing) handler.post(tick) else handler.removeCallbacks(tick)
        refreshStatus()
    }

    private fun refreshStatus() {
        status.text = "${mode.label}  •  Frame ${project.currentFrame + 1}/${project.frameCount}  •  ${fps} FPS  •  ${project.keys.size} keyframes  •  ${project.bones.size} bones"
    }

    private fun saveDocument() {
        val root = JSONObject()
        root.put("fps", fps)
        root.put("currentFrame", project.currentFrame)
        val frames = JSONArray()
        project.frames.forEach { frame ->
            val strokes = JSONArray()
            frame.strokes.forEach { s ->
                val pts = JSONArray()
                s.points.forEach { p -> pts.put(JSONArray().put(p.x).put(p.y)) }
                strokes.put(JSONObject().put("color", s.color).put("width", s.width).put("points", pts))
            }
            frames.put(JSONObject().put("strokes", strokes))
        }
        root.put("frames", frames)
        val keys = JSONArray()
        project.keys.forEach { keys.put(JSONObject().put("frame", it.frame).put("x", it.x).put("y", it.y).put("rotation", it.rotation).put("scale", it.scale)) }
        root.put("keys", keys)
        fun encodeBones(items: List<AnimationBone>): JSONArray { val a=JSONArray(); items.forEach { a.put(JSONObject().put("name",it.name).put("sx",it.start.x).put("sy",it.start.y).put("ex",it.end.x).put("ey",it.end.y)) }; return a }
        root.put("bones", encodeBones(project.bones))
        root.put("restBones", encodeBones(project.restBones))
        val boneKeys = JSONArray()
        project.boneKeys.forEach { boneKeys.put(JSONObject().put("frame",it.frame).put("bones",encodeBones(it.bones))) }
        root.put("boneKeys",boneKeys)
        val dir = File(filesDir, "animations").apply { mkdirs() }
        File(dir, "clip_animation.json").writeText(root.toString())
    }

    private fun loadDocument() {
        try {
            val f = File(File(filesDir, "animations"), "clip_animation.json")
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            fps = o.optInt("fps", 12)
            val fs = o.optJSONArray("frames") ?: JSONArray()
            project.frames.clear()
            for (i in 0 until fs.length()) {
                val strokes = fs.getJSONObject(i).optJSONArray("strokes") ?: JSONArray()
                val frame = AnimationFrame()
                for (j in 0 until strokes.length()) {
                    val s = strokes.getJSONObject(j); val pts = s.optJSONArray("points") ?: JSONArray()
                    val stroke = AnimationStroke(s.optInt("color", Color.BLACK), s.optDouble("width", 4.0).toFloat())
                    for (k in 0 until pts.length()) {
                        val p = pts.getJSONArray(k); stroke.points.add(PointF(p.getDouble(0).toFloat(), p.getDouble(1).toFloat()))
                    }
                    frame.strokes.add(stroke)
                }
                project.frames.add(frame)
            }
            if (project.frames.isEmpty()) project.frames.add(AnimationFrame())
            project.currentFrame = o.optInt("currentFrame", 0).coerceIn(0, project.frameCount - 1)
            val ks = o.optJSONArray("keys") ?: JSONArray()
            for (i in 0 until ks.length()) { val k=ks.getJSONObject(i); project.keys.add(AnimationKey(k.optInt("frame"),k.optDouble("x").toFloat(),k.optDouble("y").toFloat(),k.optDouble("rotation").toFloat(),k.optDouble("scale",1.0).toFloat())) }
            fun decodeBones(a: JSONArray?): List<AnimationBone> { val out=mutableListOf<AnimationBone>(); if(a!=null) for(i in 0 until a.length()) { val b=a.getJSONObject(i); out.add(AnimationBone(b.optString("name"),PointF(b.optDouble("sx").toFloat(),b.optDouble("sy").toFloat()),PointF(b.optDouble("ex").toFloat(),b.optDouble("ey").toFloat()))) }; return out }
            project.bones.clear(); project.bones.addAll(decodeBones(o.optJSONArray("bones")))
            project.restBones.clear(); project.restBones.addAll(decodeBones(o.optJSONArray("restBones")).ifEmpty { project.bones.map { it.copy(start=PointF(it.start.x,it.start.y),end=PointF(it.end.x,it.end.y)) } })
            project.boneKeys.clear(); val bks=o.optJSONArray("boneKeys") ?: JSONArray()
            for(i in 0 until bks.length()) { val k=bks.getJSONObject(i); project.boneKeys.add(AnimationBoneKey(k.optInt("frame"),decodeBones(k.optJSONArray("bones")))) }
        } catch (_: Exception) { toast("Não foi possível ler a animação anterior") }
    }

    private fun action(text: String, description: String, run: () -> Unit) = TextView(this).apply {
        this.text = text; contentDescription = description
        setTextColor(Color.rgb(238, 238, 235)); textSize = 12f; gravity = Gravity.CENTER
        setPadding(dp(5), dp(4), dp(5), dp(4))
        background = rounded(Color.rgb(55, 58, 65))
        setOnClickListener { run() }
    }

    private fun rounded(color: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(9).toFloat()
    }
    private fun lp(w: Int, h: Int) = LinearLayout.LayoutParams(dp(w), dp(h)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    override fun onPause() { super.onPause(); if (playing) togglePlay(); saveDocument() }
    override fun onDestroy() { handler.removeCallbacks(tick); super.onDestroy() }
}

private enum class AnimationMode(val label: String) { DRAW("Desenhar"), ERASE("Apagar"), KEY("Keyframes"), BONES("Rig") }
private data class AnimationStroke(val color: Int, val width: Float, val points: MutableList<PointF> = mutableListOf())
private data class AnimationFrame(val strokes: MutableList<AnimationStroke> = mutableListOf()) {
    fun deepCopy() = AnimationFrame(strokes.map { AnimationStroke(it.color, it.width, it.points.map { p -> PointF(p.x,p.y) }.toMutableList()) }.toMutableList())
}
private data class AnimationKey(val frame: Int, val x: Float, val y: Float, val rotation: Float, val scale: Float)
private data class AnimationBone(val name: String, val start: PointF, val end: PointF)
private data class AnimationBoneKey(val frame: Int, val bones: List<AnimationBone>)
private data class AnimationPose(val x: Float = 0f, val y: Float = 0f, val rotation: Float = 0f, val scale: Float = 1f)
private class AnimationDocument {
    val frames = mutableListOf(AnimationFrame())
    val keys = mutableListOf<AnimationKey>()
    val bones = mutableListOf(
        AnimationBone("Root", PointF(.5f,.34f), PointF(.5f,.57f)),
        AnimationBone("Arm", PointF(.5f,.40f), PointF(.37f,.52f)),
        AnimationBone("Forearm", PointF(.37f,.52f), PointF(.30f,.64f)),
        AnimationBone("Leg", PointF(.5f,.57f), PointF(.40f,.80f)),
        AnimationBone("Foot", PointF(.40f,.80f), PointF(.32f,.82f))
    )
    // Posições originais (bind pose) usadas para deformar o desenho inteiro.
    val restBones = bones.map { AnimationBone(it.name, PointF(it.start.x,it.start.y), PointF(it.end.x,it.end.y)) }.toMutableList()
    val boneKeys = mutableListOf<AnimationBoneKey>()
    var currentFrame = 0
    val frameCount get() = frames.size

    /**
     * Skinning 2D por pesos suaves: cada ponto do traço recebe influência de
     * todos os ossos próximos. Não divide o personagem em sprites/peças.
     */
    fun bonesAt(frame: Int): List<AnimationBone> {
        if (boneKeys.isEmpty()) return restBones
        val before=boneKeys.filter { it.frame<=frame }.maxByOrNull { it.frame }
        val after=boneKeys.filter { it.frame>=frame }.minByOrNull { it.frame }
        if(before==null) return after!!.bones
        if(after==null) return before.bones
        if(before.frame==after.frame) return before.bones
        val t=(frame-before.frame).toFloat()/(after.frame-before.frame)
        return before.bones.mapIndexed { i,a -> val b=after.bones.getOrNull(i) ?: a
            AnimationBone(a.name,PointF(lerp(a.start.x,b.start.x,t),lerp(a.start.y,b.start.y,t)),PointF(lerp(a.end.x,b.end.x,t),lerp(a.end.y,b.end.y,t))) }
    }

    fun deform(point: PointF, frame: Int): PointF {
        val posedBones=bonesAt(frame)
        if (posedBones.isEmpty() || restBones.isEmpty()) return PointF(point.x, point.y)
        var sumX = 0f; var sumY = 0f; var total = 0f
        for (i in posedBones.indices) {
            val rest = restBones.getOrNull(i) ?: continue
            val posed = posedBones.getOrNull(i) ?: continue
            val rx = rest.end.x - rest.start.x
            val ry = rest.end.y - rest.start.y
            val px = posed.end.x - posed.start.x
            val py = posed.end.y - posed.start.y
            val restLen = hypot(rx, ry).coerceAtLeast(.0001f)
            val poseLen = hypot(px, py).coerceAtLeast(.0001f)
            val angle = atan2(py, px) - atan2(ry, rx)
            val dx = point.x - rest.start.x
            val dy = point.y - rest.start.y
            val cs = cos(angle); val sn = sin(angle)
            val scale = (poseLen / restLen).coerceIn(.25f, 4f)
            val tx = posed.start.x + (dx * cs - dy * sn) * scale
            val ty = posed.start.y + (dx * sn + dy * cs) * scale
            val distance = distanceToSegment(point, rest.start, rest.end)
            val weight = 1f / (0.0025f + distance * distance * 18f)
            sumX += tx * weight; sumY += ty * weight; total += weight
        }
        if (total <= 0f) return PointF(point.x, point.y)
        return PointF(sumX / total, sumY / total)
    }

    private fun distanceToSegment(p: PointF, a: PointF, b: PointF): Float {
        val vx=b.x-a.x; val vy=b.y-a.y
        val d=vx*vx+vy*vy
        val t=if(d<=.000001f) 0f else (((p.x-a.x)*vx+(p.y-a.y)*vy)/d).coerceIn(0f,1f)
        return hypot(p.x-(a.x+t*vx), p.y-(a.y+t*vy))
    }
    fun poseAt(frame: Int): AnimationPose {
        if (keys.isEmpty()) return AnimationPose()
        val before = keys.filter { it.frame <= frame }.maxByOrNull { it.frame }
        val after = keys.filter { it.frame >= frame }.minByOrNull { it.frame }
        if (before == null) return after!!.toPose()
        if (after == null) return before.toPose()
        if (before.frame == after.frame) return before.toPose()
        val t = (frame - before.frame).toFloat() / (after.frame - before.frame)
        return AnimationPose(lerp(before.x,after.x,t),lerp(before.y,after.y,t),lerp(before.rotation,after.rotation,t),lerp(before.scale,after.scale,t))
    }
    private fun AnimationKey.toPose() = AnimationPose(x,y,rotation,scale)
    private fun lerp(a: Float,b: Float,t: Float) = a + (b-a)*t
}

private class AnimationStage(ctx: android.content.Context, private val doc: AnimationDocument, private val changed: () -> Unit) : View(ctx) {
    var mode = AnimationMode.DRAW
    var onionSkin = true
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND }
    private val board = RectF()
    private var active: AnimationStroke? = null
    private var draggingBone = -1
    private var draggingEnd = false
    private var selectedColor = Color.BLACK
    private var brushWidth = 4f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private val colors = intArrayOf(Color.BLACK, Color.rgb(145, 145, 145), Color.rgb(95, 100, 105), Color.rgb(165, 165, 165), Color.rgb(120, 120, 120), Color.rgb(205, 205, 205))
    private var colorIndex = 0
    fun nextColor() { colorIndex = (colorIndex + 1) % colors.size; selectedColor = colors[colorIndex]; invalidate() }
    fun nextBrushSize() { brushWidth = when (brushWidth) { 4f -> 7f; 7f -> 12f; else -> 4f }; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(232,232,232))
        val side = min(width * .88f, height * .88f)
        board.set((width-side)/2f,(height-side)/2f,(width+side)/2f,(height+side)/2f)
        paint.color = Color.WHITE; paint.style=Paint.Style.FILL; canvas.drawRect(board,paint)
        paint.color = Color.LTGRAY; paint.style=Paint.Style.STROKE; paint.strokeWidth=1f; canvas.drawRect(board,paint)
        val pose = doc.poseAt(doc.currentFrame)
        canvas.save()
        canvas.translate(pose.x*board.width(), pose.y*board.height())
        canvas.rotate(pose.rotation, board.centerX(), board.centerY())
        canvas.scale(pose.scale,pose.scale,board.centerX(),board.centerY())
        if (onionSkin && doc.currentFrame > 0) {
            doc.frames[doc.currentFrame - 1].strokes.forEach { drawStroke(canvas, it, 42) }
        }
        if (onionSkin && doc.currentFrame < doc.frameCount - 1) {
            doc.frames[doc.currentFrame + 1].strokes.forEach { drawStroke(canvas, it, 24) }
        }
        val current = doc.frames.getOrNull(doc.currentFrame)
        current?.strokes?.forEach { drawStroke(canvas,it,255) }
        canvas.restore()
        if (mode == AnimationMode.BONES) drawRig(canvas)
        if (mode == AnimationMode.KEY) {
            paint.style = Paint.Style.STROKE; paint.color = Color.rgb(105, 110, 114); paint.strokeWidth = dp(1).toFloat()
            canvas.drawRect(board, paint)
        }
        paint.style=Paint.Style.FILL; paint.color=Color.DKGRAY; paint.textSize=dp(12).toFloat()
        canvas.drawText("CANVAS  •  ${mode.label}",board.left+dp(10),board.top+dp(20),paint)
    }

    private fun drawStroke(canvas: Canvas, stroke: AnimationStroke, alpha: Int = 255) {
        if (stroke.points.isEmpty()) return
        paint.color=Color.argb(alpha, Color.red(stroke.color), Color.green(stroke.color), Color.blue(stroke.color)); paint.strokeWidth=stroke.width*resources.displayMetrics.density
        paint.style=Paint.Style.STROKE
        val first = doc.deform(stroke.points[0], doc.currentFrame)
        val path=Path(); path.moveTo(board.left+first.x*board.width(),board.top+first.y*board.height())
        for(i in 1 until stroke.points.size) { val p=doc.deform(stroke.points[i], doc.currentFrame); path.lineTo(board.left+p.x*board.width(),board.top+p.y*board.height()) }
        if(stroke.points.size==1) canvas.drawCircle(board.left+first.x*board.width(),board.top+first.y*board.height(),paint.strokeWidth/2,paint) else canvas.drawPath(path,paint)
    }

    private fun drawRig(canvas: Canvas) {
        val rig = doc.bonesAt(doc.currentFrame)
        for ((i,b) in rig.withIndex()) {
            val sx=board.left+b.start.x*board.width(); val sy=board.top+b.start.y*board.height()
            val ex=board.left+b.end.x*board.width(); val ey=board.top+b.end.y*board.height()
            paint.color=Color.rgb(105, 110, 114); paint.strokeWidth=dp(5).toFloat(); paint.style=Paint.Style.STROKE
            canvas.drawLine(sx,sy,ex,ey,paint)
            paint.style=Paint.Style.FILL; paint.color=Color.WHITE; canvas.drawCircle(sx,sy,dp(7).toFloat(),paint); canvas.drawCircle(ex,ey,dp(7).toFloat(),paint)
            paint.color=Color.rgb(70, 74, 78); paint.style=Paint.Style.STROKE; paint.strokeWidth=dp(2).toFloat(); canvas.drawCircle(sx,sy,dp(7).toFloat(),paint); canvas.drawCircle(ex,ey,dp(7).toFloat(),paint)
            if(i==doc.bones.lastIndex) { paint.style=Paint.Style.FILL; paint.textSize=dp(10).toFloat(); canvas.drawText("Arraste os pontos para ajustar o rig",board.left+dp(10),board.bottom-dp(12),paint) }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val nx=((e.x-board.left)/board.width()).coerceIn(0f,1f)
        val ny=((e.y-board.top)/board.height()).coerceIn(0f,1f)
        when(e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if(!board.contains(e.x,e.y)) return false
                if(mode==AnimationMode.DRAW) {
                    active=AnimationStroke(selectedColor,brushWidth); active!!.points.add(PointF(nx,ny))
                    doc.frames[doc.currentFrame].strokes.add(active!!)
                } else if(mode==AnimationMode.ERASE) {
                    val strokes = doc.frames[doc.currentFrame].strokes
                    val hit = strokes.indexOfLast { stroke -> stroke.points.any { p -> hypot((p.x-nx).toDouble(), (p.y-ny).toDouble()) < .035 } }
                    if (hit >= 0) strokes.removeAt(hit)
                } else if(mode==AnimationMode.KEY) {
                    lastTouchX = e.x; lastTouchY = e.y
                } else if(mode==AnimationMode.BONES) {
                    var best=Float.MAX_VALUE
                    doc.bones.forEachIndexed { i,b ->
                        val ds=hypot((b.start.x-nx).toDouble(),(b.start.y-ny).toDouble()).toFloat()
                        val de=hypot((b.end.x-nx).toDouble(),(b.end.y-ny).toDouble()).toFloat()
                        if(ds<best && ds<.07f){best=ds;draggingBone=i;draggingEnd=false}
                        if(de<best && de<.07f){best=de;draggingBone=i;draggingEnd=true}
                    }
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                if(mode==AnimationMode.DRAW) active?.points?.add(PointF(nx,ny))
                if(mode==AnimationMode.ERASE) {
                    val strokes = doc.frames[doc.currentFrame].strokes
                    val hit = strokes.indexOfLast { stroke -> stroke.points.any { p -> hypot((p.x-nx).toDouble(), (p.y-ny).toDouble()) < .035 } }
                    if (hit >= 0) strokes.removeAt(hit)
                }
                if(mode==AnimationMode.KEY) {
                    val p = doc.poseAt(doc.currentFrame)
                    doc.keys.removeAll { it.frame == doc.currentFrame }
                    doc.keys.add(AnimationKey(doc.currentFrame, p.x + (e.x-lastTouchX)/board.width(), p.y + (e.y-lastTouchY)/board.height(), p.rotation, p.scale))
                    doc.keys.sortBy { it.frame }
                    lastTouchX = e.x; lastTouchY = e.y
                }
                if(mode==AnimationMode.BONES && draggingBone>=0) {
                    val b=doc.bones[draggingBone]
                    if(draggingEnd) b.end.set(nx,ny) else b.start.set(nx,ny)
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                active=null; draggingBone=-1; changed(); invalidate(); return true
            }
        }
        return true
    }
    private fun dp(v:Int)=(v*resources.displayMetrics.density).roundToInt()
}
