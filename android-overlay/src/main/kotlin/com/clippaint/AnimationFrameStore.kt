package com.clippaint

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Local flipbook storage. Every cel is stored as a normal Clip Paint project file,
 * so the existing native painter remains the source of truth for pixels/layers.
 */
class AnimationFrameStore(
    context: Context,
    projectId: String,
    private val mainProject: File,
    private val width: Int,
    private val height: Int,
    private val dpi: Int,
    private val transparent: Boolean,
    private val paperArgb: Int
) {
    private val directory = File(context.filesDir, "clip-paint-animation/" +
        projectId.replace(Regex("[^A-Za-z0-9_-]"), "_"))
    private val metadata = File(directory, "animation.json")

    var frameCount: Int = 1
        private set
    var currentFrame: Int = 0
        private set
    var fps: Int = 12
        private set

    private fun frameFile(index: Int) = File(directory, "frame_%05d.cpd".format(index))

    fun initialize(): Boolean {
        if (!directory.exists() && !directory.mkdirs()) return false
        if (!metadata.exists()) {
            frameCount = 1
            currentFrame = 0
            fps = 12
            if (!Native.saveProject(mainProject.absolutePath)) return false
            if (!mainProject.copyTo(frameFile(0), overwrite = true).exists()) return false
            persist()
            return true
        }
        return try {
            val json = JSONObject(metadata.readText())
            frameCount = json.optInt("frames", 1).coerceIn(1, 500)
            currentFrame = json.optInt("current", 0).coerceIn(0, frameCount - 1)
            fps = json.optInt("fps", 12).coerceIn(1, 60)
            for (i in 0 until frameCount) {
                if (!frameFile(i).exists()) {
                    if (i == currentFrame && mainProject.exists()) mainProject.copyTo(frameFile(i), true)
                    else createFrameFile(i)
                }
            }
            Native.openProject(frameFile(currentFrame).absolutePath, width, height, transparent, dpi)
            persist()
            true
        } catch (_: Exception) {
            frameCount = 1
            currentFrame = 0
            fps = 12
            Native.saveProject(mainProject.absolutePath)
            mainProject.copyTo(frameFile(0), true)
            persist()
            true
        }
    }

    fun saveCurrent(): Boolean {
        val celSaved = Native.saveProject(frameFile(currentFrame).absolutePath)
        val projectSaved = Native.saveProject(mainProject.absolutePath)
        persist()
        return celSaved && projectSaved
    }

    fun select(index: Int, savePrevious: Boolean = true): Boolean {
        if (index !in 0 until frameCount) return false
        if (index == currentFrame) return true
        if (savePrevious && !saveCurrent()) return false
        if (!Native.openProject(frameFile(index).absolutePath, width, height, transparent, dpi)) return false
        currentFrame = index
        persist()
        return true
    }

    fun addBlank(): Boolean {
        if (!saveCurrent()) return false
        val index = currentFrame + 1
        frameCount++
        currentFrame = index
        if (!createFrameFile(index)) {
            frameCount--
            currentFrame--
            return false
        }
        persist()
        return true
    }

    fun duplicateCurrent(): Boolean {
        if (!saveCurrent()) return false
        val index = currentFrame + 1
        if (!frameFile(currentFrame).copyTo(frameFile(index), overwrite = true).exists()) return false
        frameCount++
        currentFrame = index
        if (!Native.openProject(frameFile(index).absolutePath, width, height, transparent, dpi)) return false
        persist()
        return true
    }

    fun deleteCurrent(): Boolean {
        if (!saveCurrent()) return false
        if (frameCount == 1) {
            frameFile(0).delete()
            currentFrame = 0
            if (!createFrameFile(0)) return false
            persist()
            return true
        }
        frameFile(currentFrame).delete()
        for (i in currentFrame + 1 until frameCount) {
            frameFile(i).copyTo(frameFile(i - 1), overwrite = true)
            frameFile(i).delete()
        }
        frameCount--
        currentFrame = currentFrame.coerceAtMost(frameCount - 1)
        if (!Native.openProject(frameFile(currentFrame).absolutePath, width, height, transparent, dpi)) return false
        persist()
        return true
    }

    fun setFps(value: Int) {
        fps = value.coerceIn(1, 60)
        persist()
    }

    fun exportFrame(index: Int, outputPath: String): Boolean {
        if (index !in 0 until frameCount) return false
        if (!Native.openProject(frameFile(index).absolutePath, width, height, transparent, dpi)) return false
        return Native.exportPng(outputPath)
    }

    fun restore(index: Int): Boolean {
        if (index !in 0 until frameCount) return false
        currentFrame = index
        val opened = Native.openProject(frameFile(index).absolutePath, width, height, transparent, dpi)
        persist()
        return opened
    }

    private fun createFrameFile(index: Int): Boolean {
        val file = frameFile(index)
        file.parentFile?.mkdirs()
        if (!Native.openProject(file.absolutePath, width, height, transparent, dpi)) return false
        if (!transparent) Native.setPaperColor(paperArgb)
        return Native.saveProject(file.absolutePath)
    }

    private fun persist() {
        try {
            metadata.writeText(JSONObject()
                .put("format", 1)
                .put("frames", frameCount)
                .put("current", currentFrame)
                .put("fps", fps)
                .toString())
        } catch (_: Exception) { }
    }
}
