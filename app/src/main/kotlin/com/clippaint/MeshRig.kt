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
    val rest = mutableListOf<PointF>()
    val posed = mutableListOf<PointF>()
    val triangles = mutableListOf<IntArray>()

    val isUsable: Boolean get() = rest.size >= 3 && triangles.isNotEmpty()

    fun clear() {
        Native.meshClear()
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

    private fun pushNative() {
        val vertices = FloatArray(rest.size * 4)
        rest.indices.forEach { i ->
            vertices[i * 4] = rest[i].x; vertices[i * 4 + 1] = rest[i].y
            vertices[i * 4 + 2] = posed[i].x; vertices[i * 4 + 3] = posed[i].y
        }
        Native.meshReplace(vertices, triangleArray())
    }

    fun bindToCurrentPose() {
        rest.clear()
        posed.forEach { rest.add(PointF(it.x, it.y)) }
        pushNative()
    }

    fun createGrid(left: Float, top: Float, right: Float, bottom: Float, requestedSpacing: Float): Float {
        clear()
        if (!Native.meshGenerateGrid(left, top, right, bottom, requestedSpacing)) return requestedSpacing
        pullNative()
        return requestedSpacing
        var step = requestedSpacing.coerceAtLeast(24f)
        var columns: Int
        var rows: Int
        while (true) {
            columns = ceil((right - left).coerceAtLeast(1f) / step).toInt().coerceAtLeast(1)
            rows = ceil((bottom - top).coerceAtLeast(1f) / step).toInt().coerceAtLeast(1)
            if ((columns + 1) * (rows + 1) <= 600) break
            step *= 1.25f
        }
        for (y in 0..rows) {
            val py = top + (bottom - top) * y / rows
            for (x in 0..columns) {
                val px = left + (right - left) * x / columns
                rest.add(PointF(px, py))
                posed.add(PointF(px, py))
            }
        }
        val stride = columns + 1
        for (y in 0 until rows) {
            for (x in 0 until columns) {
                val a = y * stride + x
                val b = a + 1
                val c = a + stride + 1
                val d = a + stride
                triangles.add(intArrayOf(a, b, c))
                triangles.add(intArrayOf(a, c, d))
            }
        }
        return step
    }

    fun retriangulate() {
        triangles.clear()
        val n = rest.size
        if (n < 3 || n > 600) return
        val points = ArrayList<PointF>(n + 3)
        rest.forEach { points.add(PointF(it.x, it.y)) }
        var minX = rest.minOf { it.x }
        var maxX = rest.maxOf { it.x }
        var minY = rest.minOf { it.y }
        var maxY = rest.maxOf { it.y }
        val span = max(maxX - minX, maxY - minY).coerceAtLeast(1f)
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        points.add(PointF(cx - 20f * span, cy - span))
        points.add(PointF(cx, cy + 20f * span))
        points.add(PointF(cx + 20f * span, cy - span))
        data class Edge(val a: Int, val b: Int, var count: Int = 1)
        var work = mutableListOf(intArrayOf(n, n + 1, n + 2))

        for (index in 0 until n) {
            val bad = work.filter { circumcircleContains(it, points, points[index]) }
            val edgeMap = linkedMapOf<Long, Edge>()
            fun addEdge(a: Int, b: Int) {
                val lo = min(a, b); val hi = max(a, b)
                val key = (lo.toLong() shl 32) or (hi.toLong() and 0xffffffffL)
                val old = edgeMap[key]
                if (old == null) edgeMap[key] = Edge(a, b) else old.count++
            }
            bad.forEach { t ->
                addEdge(t[0], t[1]); addEdge(t[1], t[2]); addEdge(t[2], t[0])
            }
            work.removeAll(bad.toSet())
            edgeMap.values.filter { it.count == 1 }.forEach { edge ->
                var a = edge.a; var b = edge.b
                val area = cross(points[a], points[b], points[index])
                if (abs(area) < 0.0001f) return@forEach
                if (area < 0f) { val swap = a; a = b; b = swap }
                work.add(intArrayOf(a, b, index))
            }
        }
        work.filter { it.all { index -> index < n } }.forEach { triangles.add(it) }
    }

    private fun circumcircleContains(t: IntArray, points: List<PointF>, p: PointF): Boolean {
        val a = points[t[0]]; val b = points[t[1]]; val c = points[t[2]]
        val d = 2f * (a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y))
        if (abs(d) < 0.00001f) return false
        val aa = a.x * a.x + a.y * a.y
        val bb = b.x * b.x + b.y * b.y
        val cc = c.x * c.x + c.y * c.y
        val ux = (aa * (b.y - c.y) + bb * (c.y - a.y) + cc * (a.y - b.y)) / d
        val uy = (aa * (c.x - b.x) + bb * (a.x - c.x) + cc * (b.x - a.x)) / d
        val r2 = (ux - a.x) * (ux - a.x) + (uy - a.y) * (uy - a.y)
        val p2 = (ux - p.x) * (ux - p.x) + (uy - p.y) * (uy - p.y)
        return p2 <= r2 + max(0.001f, r2 * 0.000001f)
    }

    private fun cross(a: PointF, b: PointF, c: PointF) =
        (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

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

    fun toJson(): JSONObject {
        val vertices = JSONArray()
        rest.indices.forEach { i ->
            val a = rest[i]; val b = posed[i]
            vertices.put(JSONArray().put(a.x).put(a.y).put(b.x).put(b.y))
        }
        val faces = JSONArray()
        triangles.forEach { faces.put(JSONArray().put(it[0]).put(it[1]).put(it[2])) }
        return JSONObject().put("vertices", vertices).put("triangles", faces)
            .put("version", 1)
    }

    companion object {
        fun fromJson(json: JSONObject): MeshModel {
            val model = MeshModel()
            val vertices = json.optJSONArray("vertices") ?: JSONArray()
            for (i in 0 until min(vertices.length(), 600)) {
                val v = vertices.optJSONArray(i) ?: continue
                if (v.length() < 4) continue
                model.rest.add(PointF(v.optDouble(0).toFloat(), v.optDouble(1).toFloat()))
                model.posed.add(PointF(v.optDouble(2).toFloat(), v.optDouble(3).toFloat()))
            }
            val faces = json.optJSONArray("triangles") ?: JSONArray()
            for (i in 0 until faces.length()) {
                val t = faces.optJSONArray(i) ?: continue
                if (t.length() < 3) continue
                val a = t.optInt(0, -1); val b = t.optInt(1, -1); val c = t.optInt(2, -1)
                if (a in model.rest.indices && b in model.rest.indices && c in model.rest.indices)
                    model.triangles.add(intArrayOf(a, b, c))
            }
            model.pushNative()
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
        set(value) { field = value; invalidate() }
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
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (changed && mode != MeshEditMode.ADD && model.isUsable) {
                    if (onCommitDeformation()) {
                        model.bindToCurrentPose()
                        onMeshChanged()
                    }
                }
                if (mode == MeshEditMode.ADD && changed) onMeshChanged()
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
