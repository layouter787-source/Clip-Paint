package com.clippaint

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class MeshEditMode { ADD, TRANSFORM, SMUDGE }

/**
 * Triangular layer mesh. "rest" identifies pixels in the bind image; "posed"
 * identifies where those pixels are currently mapped.
 */
class MeshModel {
    init { Native.meshClear() }

    val rest = mutableListOf<PointF>()
    val posed = mutableListOf<PointF>()
    val triangles = mutableListOf<IntArray>()

    val isUsable: Boolean get() = rest.size >= 3 && triangles.isNotEmpty()

    fun clear() {
        Native.meshClearUndoable()
        rest.clear()
        posed.clear()
        triangles.clear()
    }

    fun addPoint(x: Float, y: Float): Boolean {
        if (rest.size >= 600 || !Native.meshAddPoint(x, y)) return false
        pullNative()
        return true
    }

    fun moveVertex(index: Int, x: Float, y: Float): Boolean {
        if (!Native.meshMoveVertex(index, x, y)) return false
        if (index in posed.indices) posed[index].set(x, y)
        return true
    }

    fun smudge(x: Float, y: Float, dx: Float, dy: Float, radius: Float, strength: Float): Boolean {
        if (!Native.meshSmudge(x, y, dx, dy, radius, strength)) return false
        pullNative()
        return true
    }

    private fun pullNative() {
        val v = Native.meshVertices()
        val t = Native.meshTriangles()
        rest.clear(); posed.clear(); triangles.clear()
        for (i in v.indices step 4) if (i + 3 < v.size) {
            rest.add(PointF(v[i], v[i + 1]))
            posed.add(PointF(v[i + 2], v[i + 3]))
        }
        for (i in t.indices step 3) if (i + 2 < t.size)
            triangles.add(intArrayOf(t[i], t[i + 1], t[i + 2]))
    }
    fun reloadFromNative() = pullNative()

    fun bindToCurrentPose() {
        if (Native.meshBindToCurrentPose()) pullNative()
    }

    fun createGrid(left: Float, top: Float, right: Float, bottom: Float, requestedSpacing: Float): Float {
        if (!Native.meshGenerateGrid(left, top, right, bottom, requestedSpacing)) return requestedSpacing
        pullNative()
        return requestedSpacing
    }

    fun restArray() = FloatArray(rest.size * 2).also { out ->
        rest.forEachIndexed { i, p -> out[i * 2] = p.x; out[i * 2 + 1] = p.y }
    }

    fun posedArray() = FloatArray(posed.size * 2).also { out ->
        posed.forEachIndexed { i, p -> out[i * 2] = p.x; out[i * 2 + 1] = p.y }
    }

    fun triangleArray() = IntArray(triangles.size * 3).also { out ->
        triangles.forEachIndexed { i, t ->
            out[i * 3] = t[0]; out[i * 3 + 1] = t[1]; out[i * 3 + 2] = t[2]
        }
    }

    companion object {
        fun fromLegacyJson(json: JSONObject): MeshModel {
            val model = MeshModel()
            val vertices = json.optJSONArray("vertices") ?: JSONArray()
            for (i in 0 until min(vertices.length(), 600)) {
                val v = vertices.optJSONArray(i) ?: continue
                if (v.length() < 4) continue
                val values = FloatArray(4) { v.optDouble(it).toFloat() }
                if (values.any { !it.isFinite() }) continue
                model.rest.add(PointF(values[0], values[1]))
                model.posed.add(PointF(values[2], values[3]))
            }
            val faces = json.optJSONArray("triangles") ?: JSONArray()
            for (i in 0 until faces.length()) {
                val t = faces.optJSONArray(i) ?: continue
                if (t.length() < 3) continue
                val a = t.optInt(0, -1)
                val b = t.optInt(1, -1)
                val d = t.optInt(2, -1)
                if (a in model.rest.indices && b in model.rest.indices && d in model.rest.indices) {
                    model.triangles.add(intArrayOf(a, b, d))
                }
            }
            val packed = FloatArray(model.rest.size * 4)
            model.rest.indices.forEach { i ->
                packed[i * 4] = model.rest[i].x
                packed[i * 4 + 1] = model.rest[i].y
                packed[i * 4 + 2] = model.posed[i].x
                packed[i * 4 + 3] = model.posed[i].y
            }
            Native.meshReplace(packed, model.triangleArray())
            Native.meshResetHistory()
            model.pullNative()
            return model
        }
    }
}

/** Canvas overlay used only while editing a mesh. Drawing remains in the native canvas below. */
class MeshOverlayView(
    context: Context,
    var model: MeshModel,
    private val onCommitDeformation: () -> Boolean,
    private val onMeshChanged: () -> Unit
) : View(context) {
    var meshEditingEnabled = false
        set(value) { if (field != value) { field = value; invalidate() } }
    var mode = MeshEditMode.ADD
        set(value) { field = value; invalidate() }
    var pointSpacing = 54f
    var smudgeRadius = 115f
    var smudgeStrength = 0.72f

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(166, 220, 205)
        style = Paint.Style.STROKE
        strokeWidth = dp(0.85f)
    }
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(235, 244, 238)
        style = Paint.Style.FILL
    }
    private val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(245, 183, 87)
        style = Paint.Style.STROKE
        strokeWidth = dp(1.4f)
    }
    private var downDoc = PointF()
    private var lastDoc = PointF()
    private var draggedIndex = -1
    private var changed = false

    init { setWillNotDraw(false) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!meshEditingEnabled || model.rest.isEmpty()) return
        linePaint.alpha = 210
        model.triangles.forEach { tri ->
            if (tri.any { it !in model.posed.indices }) return@forEach
            val a = screen(model.posed[tri[0]]) ?: return@forEach
            val b = screen(model.posed[tri[1]]) ?: return@forEach
            val c = screen(model.posed[tri[2]]) ?: return@forEach
            canvas.drawLine(a.x, a.y, b.x, b.y, linePaint)
            canvas.drawLine(b.x, b.y, c.x, c.y, linePaint)
            canvas.drawLine(c.x, c.y, a.x, a.y, linePaint)
        }
        model.posed.forEachIndexed { i, point ->
            val s = screen(point) ?: return@forEachIndexed
            canvas.drawCircle(s.x, s.y, dp(if (i == draggedIndex) 3.8f else 2.1f), nodePaint)
            if (i == draggedIndex) canvas.drawCircle(s.x, s.y, dp(7f), selectedPaint)
        }
    }

    private fun screen(p: PointF): PointF? {
        val s = runCatching { Native.docToScreen(p.x, p.y) }.getOrNull() ?: return null
        if (s.size < 2) return null
        return PointF(s[0], s[1])
    }

    private fun doc(x: Float, y: Float): PointF {
        val d = Native.screenToDoc(x, y)
        return PointF(d[0], d[1])
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!meshEditingEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                Native.meshBeginEdit()
                downDoc = doc(event.x, event.y)
                lastDoc = PointF(downDoc.x, downDoc.y)
                changed = false
                draggedIndex = -1
                when (mode) {
                    MeshEditMode.ADD -> addPointAt(downDoc)
                    MeshEditMode.TRANSFORM -> {
                        draggedIndex = nearestVertex(downDoc, 28f / Native.getZoom().coerceAtLeast(0.02f))
                    }
                    MeshEditMode.SMUDGE -> Unit
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val current = doc(event.x, event.y)
                when (mode) {
                    MeshEditMode.ADD -> {
                        if (distance(current, lastDoc) >= pointSpacing.coerceAtLeast(8f)) {
                            addPointAt(current)
                            lastDoc = PointF(current.x, current.y)
                        }
                    }
                    MeshEditMode.TRANSFORM -> {
                        if (draggedIndex >= 0) {
                            changed = model.moveVertex(draggedIndex, current.x, current.y) || changed
                        }
                    }
                    MeshEditMode.SMUDGE -> {
                        val dx = current.x - lastDoc.x
                        val dy = current.y - lastDoc.y
                        if (abs(dx) + abs(dy) > 0.001f) {
                            val radius = smudgeRadius.coerceAtLeast(1f)
                            changed = model.smudge(lastDoc.x, lastDoc.y, dx, dy, radius, smudgeStrength) || changed
                            lastDoc = PointF(current.x, current.y)
                        }
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                var commit = changed
                if (changed && mode != MeshEditMode.ADD && model.isUsable) {
                    if (onCommitDeformation()) {
                        model.bindToCurrentPose()
                    } else {
                        commit = false
                    }
                }
                if (commit) {
                    Native.meshCommitEdit()
                    onMeshChanged()
                } else {
                    Native.meshCancelEdit()
                    model.reloadFromNative()
                }
                draggedIndex = -1
                changed = false
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                Native.meshCancelEdit()
                model.reloadFromNative()
                draggedIndex = -1
                changed = false
                invalidate()
                return true
            }
        }
        return true
    }

    private fun addPointAt(p: PointF) {
        if (model.rest.size >= 600) return
        if (model.rest.isNotEmpty() && model.rest.none { distance(it, p) < 3f }) {
            if (model.addPoint(p.x, p.y)) changed = true
        } else if (model.rest.isEmpty()) {
            if (model.addPoint(p.x, p.y)) changed = true
        }
    }

    private fun nearestVertex(p: PointF, radius: Float): Int {
        var best = -1
        var bestDistance = radius
        model.posed.forEachIndexed { i, q ->
            val d = distance(p, q)
            if (d < bestDistance) { bestDistance = d; best = i }
        }
        return best
    }

    private fun distance(a: PointF, b: PointF): Float = hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()
    private fun dp(value: Float) = value * resources.displayMetrics.density
}
