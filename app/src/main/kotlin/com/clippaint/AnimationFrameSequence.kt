package com.clippaint

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Keeps the raster exposure sheet independent from timeline positions.
 *
 * A null assetPath with blank=false is a held exposure: it resolves to the
 * nearest earlier drawing. A blank slot explicitly breaks that exposure.
 * When a held frame is edited, the caller asks for an edit file and the
 * sequence assigns a new, stable asset instead of overwriting its source.
 */
internal class AnimationFrameSequence(
    private val projectDirectory: File,
    private val baseProjectFile: File
) {
    internal data class Slot(
        val id: Long,
        var assetPath: String? = null,
        var blank: Boolean = false
    )

    val slots = mutableListOf<Slot>()
    private var nextId = System.currentTimeMillis().coerceAtLeast(1L)

    fun restore(array: JSONArray?) {
        slots.clear()
        if (array == null) return
        var largestId = 0L
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optLong("id", index + 1L).coerceAtLeast(1L)
            val path = item.optString("asset", "").takeIf { it.isNotBlank() && it != "null" }
            slots.add(Slot(id, path, item.optBoolean("blank", false)))
            largestId = maxOf(largestId, id)
        }
        nextId = maxOf(nextId, largestId + 1L)
    }

    fun toJson(): JSONArray {
        val result = JSONArray()
        slots.forEach { slot ->
            result.put(
                JSONObject()
                    .put("id", slot.id)
                    .put("asset", slot.assetPath ?: JSONObject.NULL)
                    .put("blank", slot.blank)
            )
        }
        return result
    }

    /** One-time migration from the old frame_0002.cpd naming scheme. */
    fun initializeLegacy(duration: Int) {
        if (slots.isNotEmpty()) {
            ensureDuration(duration)
            return
        }
        val count = duration.coerceIn(1, 2000)
        val oldFramesDirectory = File(projectDirectory, "animation/frames")
        repeat(count) { index ->
            val candidate = if (index == 0) {
                baseProjectFile
            } else {
                File(oldFramesDirectory, "frame_%04d.cpd".format(index + 1))
            }
            val path = if (candidate.isFile) storePath(candidate) else null
            slots.add(Slot(nextId++, path, false))
        }
    }

    fun ensureDuration(duration: Int) {
        val wanted = duration.coerceIn(1, 2000)
        while (slots.size < wanted) slots.add(Slot(nextId++))
        while (slots.size > wanted) slots.removeAt(slots.lastIndex)
    }

    fun insertBlank(index: Int) {
        val at = index.coerceIn(0, slots.size)
        slots.add(at, Slot(nextId++, null, true))
    }

    /** Inserts a new exposure immediately after sourceIndex without sharing a writable file. */
    fun insertDuplicate(index: Int, sourceIndex: Int) {
        val source = slots.getOrNull(sourceIndex)
        val at = index.coerceIn(0, slots.size)
        slots.add(at, Slot(nextId++, null, source?.blank == true))
    }

    fun remove(index: Int) {
        if (index in slots.indices && slots.size > 1) slots.removeAt(index)
    }

    /**
     * Returns the drawing visible at this time. Blank slots stop exposure
     * inheritance; empty non-blank slots hold the previous drawing.
     */
    fun sourceFile(frame: Int): File? {
        if (slots.isEmpty() || frame !in slots.indices) return null
        for (index in frame downTo 0) {
            val slot = slots[index]
            if (slot.blank) return null
            val stored = slot.assetPath ?: continue
            val file = resolvePath(stored)
            if (file.isFile) return file
        }
        return null
    }

    /** Returns a unique writable asset for this slot, never an inherited source. */
    fun assetFileForWrite(frame: Int): File {
        ensureDuration(frame + 1)
        val slot = slots[frame]
        val ownPath = slot.assetPath
        if (!ownPath.isNullOrBlank()) {
            val ownFile = resolvePath(ownPath)
            if (ownFile.isFile) return ownFile
        }
        val directory = File(projectDirectory, "animation/frame-assets")
        if (!directory.exists()) directory.mkdirs()
        return File(directory, "frame_${slot.id}.cpd")
    }

    fun markSaved(frame: Int, file: File) {
        ensureDuration(frame + 1)
        val slot = slots[frame]
        slot.assetPath = storePath(file)
        slot.blank = false
    }

    private fun storePath(file: File): String {
        val absolute = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        val root = runCatching { projectDirectory.canonicalPath.trimEnd(File.separatorChar) + File.separator }
            .getOrDefault(projectDirectory.absolutePath.trimEnd(File.separatorChar) + File.separator)
        return if (absolute.startsWith(root)) absolute.substring(root.length) else absolute
    }

    private fun resolvePath(path: String): File {
        val stored = File(path)
        return if (stored.isAbsolute) stored else File(projectDirectory, path)
    }
}
