package com.clippaint

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Raster exposure book ported from the Dreams2D ContentModel/AnimOps design.
 *
 * Every timeline clip owns an independent exposure sheet. A slot with an asset
 * starts a new cel; an empty non-blank slot holds the preceding cel; a blank
 * slot explicitly stops that hold. Cels have stable identities and are never
 * overwritten when a held exposure is edited.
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

    private val sheets = linkedMapOf<Long, MutableList<Slot>>()
    private var nextId = System.currentTimeMillis().coerceAtLeast(1L)

    fun restore(sheetsJson: JSONObject?, legacySlots: JSONArray?, legacyClipId: Long?) {
        sheets.clear()
        var largestId = 0L
        if (sheetsJson != null) {
            val keys = sheetsJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val clipId = key.toLongOrNull() ?: continue
                val array = sheetsJson.optJSONArray(key) ?: continue
                val slots = mutableListOf<Slot>()
                // Older builds extended every new Flipbook to 24 slots. Those
                // trailing entries had no cel and blank=false, so they were
                // incorrectly interpreted as held exposures. Drop only that
                // automatic tail; explicit blank frames (blank=true) survive.
                var effectiveLength = array.length()
                while (effectiveLength > 1) {
                    val tail = array.optJSONObject(effectiveLength - 1) ?: break
                    val tailPath = tail.optString("asset", "").takeIf {
                        it.isNotBlank() && it != "null"
                    }
                    if (tailPath == null && !tail.optBoolean("blank", false)) {
                        effectiveLength--
                    } else break
                }
                for (index in 0 until effectiveLength) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optLong("id", index + 1L).coerceAtLeast(1L)
                    val path = item.optString("asset", "").takeIf { it.isNotBlank() && it != "null" }
                    // A missing cel is an empty drawing, never an implicit hold.
                    val blank = item.optBoolean("blank", false) || path == null
                    slots.add(Slot(id, path, blank))
                    largestId = maxOf(largestId, id)
                }
                sheets[clipId] = slots
            }
        }

        // One-time migration of the previous global frameSlots format into the
        // selected clip. Other clips must not inherit the same raster drawings.
        if (sheets.isEmpty() && legacySlots != null && legacyClipId != null && legacyClipId > 0L) {
            val migrated = mutableListOf<Slot>()
            var effectiveLength = legacySlots.length()
            while (effectiveLength > 1) {
                val tail = legacySlots.optJSONObject(effectiveLength - 1) ?: break
                val tailPath = tail.optString("asset", "").takeIf {
                    it.isNotBlank() && it != "null"
                }
                if (tailPath == null && !tail.optBoolean("blank", false)) {
                    effectiveLength--
                } else break
            }
            for (index in 0 until effectiveLength) {
                val item = legacySlots.optJSONObject(index) ?: continue
                val id = item.optLong("id", index + 1L).coerceAtLeast(1L)
                val path = item.optString("asset", "").takeIf { it.isNotBlank() && it != "null" }
                val blank = item.optBoolean("blank", false) || path == null
                migrated.add(Slot(id, path, blank))
                largestId = maxOf(largestId, id)
            }
            if (migrated.isNotEmpty()) sheets[legacyClipId] = migrated
        }
        nextId = maxOf(nextId, largestId + 1L)
    }

    fun toJson(): JSONObject {
        val result = JSONObject()
        sheets.forEach { (clipId, slots) ->
            val array = JSONArray()
            slots.forEach { slot ->
                array.put(
                    JSONObject()
                        .put("id", slot.id)
                        .put("asset", slot.assetPath ?: JSONObject.NULL)
                        .put("blank", slot.blank)
                )
            }
            result.put(clipId.toString(), array)
        }
        return result
    }

    fun ensureDuration(clipId: Long, duration: Int) {
        if (clipId <= 0L) return
        val slots = sheets.getOrPut(clipId) { mutableListOf() }
        val wanted = duration.coerceIn(0, 2000)
        while (slots.size < wanted) slots.add(Slot(nextId++, null, true))
        while (slots.size > wanted) slots.removeAt(slots.lastIndex)
    }

    /** Migrates old frame_0002.cpd projects into the first clip only. */
    fun initializeLegacy(clipId: Long, duration: Int) {
        if (clipId <= 0L) return
        val existing = sheets[clipId]
        if (!existing.isNullOrEmpty()) {
            ensureDuration(clipId, duration)
            return
        }
        val slots = mutableListOf<Slot>()
        val oldFramesDirectory = File(projectDirectory, "animation/frames")
        val requestedDuration = duration.coerceIn(1, 2000)
        // Only import legacy frames that really exist. Old projects could have
        // 24 pre-created timeline positions even when only the first cel was saved.
        var importedCount = 1
        for (index in 1 until requestedDuration) {
            if (File(oldFramesDirectory, "frame_%04d.cpd".format(index + 1)).isFile) {
                importedCount = index + 1
            }
        }
        repeat(importedCount) { index ->
            val candidate = if (index == 0) {
                baseProjectFile
            } else {
                File(oldFramesDirectory, "frame_%04d.cpd".format(index + 1))
            }
            val path = if (candidate.isFile) storePath(candidate) else null
            // Missing old frame files represent empty frames; never hold the
            // previous drawing just because a pre-created slot had no asset.
            slots.add(Slot(nextId++, path, path == null))
        }
        sheets[clipId] = slots
    }

    fun insertBlank(clipId: Long, index: Int) {
        val slots = sheets.getOrPut(clipId) { mutableListOf() }
        val at = index.coerceIn(0, slots.size)
        slots.add(at, Slot(nextId++, null, true))
    }

    /**
     * Duplicates the actual referenced cel into an independent CPD asset,
     * matching Dreams2D duplicate_cel semantics. Editing the new exposure
     * can never mutate the source exposure.
     */
    fun insertDuplicate(clipId: Long, index: Int, sourceIndex: Int) {
        val slots = sheets.getOrPut(clipId) { mutableListOf() }
        val at = index.coerceIn(0, slots.size)
        val source = sourceFile(clipId, sourceIndex)
        val slot = Slot(nextId++, null, source == null)
        if (source != null && source.isFile) {
            val target = assetFileForWrite(clipId, at, slot)
            target.parentFile?.mkdirs()
            runCatching {
                source.copyTo(target, overwrite = true)
                slot.assetPath = storePath(target)
                slot.blank = false
            }.onFailure {
                slot.blank = true
            }
        }
        slots.add(at, slot)
    }

    fun remove(clipId: Long, index: Int) {
        val slots = sheets[clipId] ?: return
        if (index in slots.indices) slots.removeAt(index)
    }

    /** Returns the cel visible at a clip-local frame, resolving hold exposures. */
    fun sourceFile(clipId: Long, frame: Int): File? {
        val slots = sheets[clipId] ?: return null
        if (frame !in slots.indices) return null
        for (index in frame downTo 0) {
            val slot = slots[index]
            if (slot.blank) return null
            val stored = slot.assetPath ?: continue
            val file = resolvePath(stored)
            if (file.isFile) return file
        }
        return null
    }

    /** Returns this slot's unique writable cel file; inherited sources are never returned. */
    fun assetFileForWrite(clipId: Long, frame: Int): File {
        ensureDuration(clipId, frame + 1)
        val slots = sheets.getValue(clipId)
        return assetFileForWrite(clipId, frame, slots[frame])
    }

    private fun assetFileForWrite(clipId: Long, frame: Int, slot: Slot): File {
        val ownPath = slot.assetPath
        if (!ownPath.isNullOrBlank()) {
            val ownFile = resolvePath(ownPath)
            if (ownFile.isFile) return ownFile
        }
        return File(
            File(projectDirectory, "animation/frame-assets/clip_$clipId"),
            "cel_${slot.id}.cpd"
        )
    }

    fun markSaved(clipId: Long, frame: Int, file: File) {
        ensureDuration(clipId, frame + 1)
        val slot = sheets.getValue(clipId)[frame]
        slot.assetPath = storePath(file)
        slot.blank = false
    }

    /**
     * Drops only automatically-created trailing exposures that have neither a
     * cel asset nor an explicit blank marker. Explicit blank frames and saved
     * cels are kept; this removes the old 24-slot empty startup timeline.
     */
    fun trimUninitializedTail(clipId: Long, keepAtLeast: Int = 1) {
        val slots = sheets[clipId] ?: return
        val minimum = keepAtLeast.coerceAtLeast(0)
        while (slots.size > minimum) {
            val last = slots.last()
            if (last.blank || !last.assetPath.isNullOrBlank()) break
            slots.removeAt(slots.lastIndex)
        }
    }

    fun clipDuration(clipId: Long): Int = sheets[clipId]?.size ?: 0

    private fun storePath(file: File): String {
        val absolute = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        val root = runCatching {
            projectDirectory.canonicalPath.trimEnd(File.separatorChar) + File.separator
        }.getOrDefault(projectDirectory.absolutePath.trimEnd(File.separatorChar) + File.separator)
        return if (absolute.startsWith(root)) absolute.substring(root.length) else absolute
    }

    private fun resolvePath(path: String): File {
        val stored = File(path)
        return if (stored.isAbsolute) stored else File(projectDirectory, path)
    }
}
