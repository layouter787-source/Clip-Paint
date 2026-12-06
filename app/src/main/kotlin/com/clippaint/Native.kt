package com.clippaint

import android.content.res.AssetManager
import android.view.Surface
import java.nio.ByteBuffer

/** Ponte JNI para o motor nativo em C++ (libnative-lib.so). */
object Native {
    init {
        System.loadLibrary("native-lib")
    }

    // ---- ciclo de vida / projeto ----
    @JvmStatic external fun initEngine(assets: AssetManager, filesDir: String, extDir: String, density: Float)
    @JvmStatic external fun openProject(path: String, w: Int, h: Int, transparent: Boolean, dpi: Int): Boolean
    /** Abre um frame do mesmo projecto preservando zoom e deslocamento do canvas. */
    @JvmStatic external fun openFrameProject(path: String, w: Int, h: Int, transparent: Boolean, dpi: Int): Boolean
    @JvmStatic external fun saveProject(path: String): Boolean
    @JvmStatic external fun exportPng(path: String): Boolean
    @JvmStatic external fun saveThumbnail(path: String, maxSize: Int): Boolean
    /** Exporta a composição do frame ativo; withPaper=false preserva alfa para mascarar onion skins. */
    @JvmStatic external fun saveActivePreview(path: String, maxSize: Int, withPaper: Boolean): Boolean
    /** Renderiza um ficheiro CPD sem modificar o documento ativo; withPaper=false preserva alfa para onion skin. */
    @JvmStatic external fun saveProjectPreview(sourcePath: String, outputPath: String, maxSize: Int, withPaper: Boolean): Boolean
    @JvmStatic external fun surfaceCreated(surface: Surface)
    @JvmStatic external fun surfaceDestroyed()
    @JvmStatic external fun requestRender()
    @JvmStatic external fun setAnimationPose(x: Float, y: Float, scale: Float, rotationDegrees: Float, opacity: Float)
    @JvmStatic external fun clearAnimationPose()
    @JvmStatic external fun setMargins(top: Float, bottom: Float)
    @JvmStatic external fun fitView()
    @JvmStatic external fun resetRotation()
    @JvmStatic external fun docWidth(): Int
    @JvmStatic external fun docHeight(): Int
    @JvmStatic external fun docContentRevision(): Long
    @JvmStatic external fun getZoom(): Float

    // ---- malha de deformacao (coordenadas no espaco do documento) ----
    @JvmStatic external fun screenToDoc(x: Float, y: Float): FloatArray
    @JvmStatic external fun docToScreen(x: Float, y: Float): FloatArray
    @JvmStatic external fun activeLayerBounds(): FloatArray
    @JvmStatic external fun deformActiveLayer(rest: FloatArray, posed: FloatArray, triangles: IntArray): Boolean

    // Operacoes geometricas da malha executadas no motor nativo C++.
    @JvmStatic external fun meshClear()
    @JvmStatic external fun meshGenerateGrid(left: Float, top: Float, right: Float, bottom: Float, spacing: Float): Boolean
    @JvmStatic external fun meshAddPoint(x: Float, y: Float): Boolean
    @JvmStatic external fun meshMoveVertex(index: Int, x: Float, y: Float): Boolean
    @JvmStatic external fun meshSmudge(x: Float, y: Float, dx: Float, dy: Float, radius: Float, strength: Float): Boolean
    /** Cada vertice: restX, restY, posedX, posedY. */
    @JvmStatic external fun meshVertices(): FloatArray
    @JvmStatic external fun meshTriangles(): IntArray
    @JvmStatic external fun meshReplace(vertices: FloatArray, triangles: IntArray): Boolean
    @JvmStatic external fun meshSave(path: String): Boolean
    @JvmStatic external fun meshLoad(path: String): Boolean
    @JvmStatic external fun meshResetHistory()
    @JvmStatic external fun meshClearUndoable(): Boolean
    @JvmStatic external fun meshBeginEdit()
    @JvmStatic external fun meshCommitEdit(): Boolean
    @JvmStatic external fun meshCancelEdit()
    @JvmStatic external fun meshBindToCurrentPose(): Boolean

    /** [acao, indice, nPonteiros, tempo] + por ponteiro [id, tipo, x, y, pressao, nHist] + nHist*[x, y, pressao, tempo] */
    @JvmStatic external fun touch(data: ByteBuffer, usedLength: Int)

    // ---- relogio da timeline (motor de animacao C++) ----
    @JvmStatic external fun timelineReset(frame: Int)
    @JvmStatic external fun timelineAdvance(duration: Int, fps: Int, elapsedNanos: Long): Int

    // ---- interpolacao de transformacoes de clips (motor C++) ----
    @JvmStatic external fun animationClearAll()
    @JvmStatic external fun animationClearClip(clipId: Long)
    @JvmStatic external fun animationSetBasePose(clipId: Long, x: Float, y: Float, scale: Float, rotation: Float, opacity: Float)
    @JvmStatic external fun animationSetKeyframe(clipId: Long, frame: Int, x: Float, y: Float, scale: Float, rotation: Float, opacity: Float)
    @JvmStatic external fun animationRemoveKeyframe(clipId: Long, frame: Int)
    /** Substitui base + todos os keyframes numa única passagem JNI. Cada pose contém 5 floats. */
    @JvmStatic external fun animationReplaceClip(clipId: Long, baseX: Float, baseY: Float, baseScale: Float, baseRotation: Float, baseOpacity: Float, frames: IntArray, packedPoses: FloatArray): Boolean
    @JvmStatic external fun animationEvaluatePose(clipId: Long, frame: Int, outPose: FloatArray): Boolean

    // ---- estado (consultado por polling) ----
    /** [podeDesfazer, podeRefazer, ferramenta, transformando, temSelecao, cor, camadaAtiva, nCamadas, revisao, toastSeq] */
    @JvmStatic external fun state(): IntArray
    @JvmStatic external fun toastText(): String
    @JvmStatic external fun undo()
    @JvmStatic external fun redo()

    // ---- ferramentas e cor ----
    /** 0 pincel, 1 borracha, 2 tinta, 3 laco, 4 conta-gotas */
    @JvmStatic external fun setTool(tool: Int)
    @JvmStatic external fun getTool(): Int
    /** Applies the active color to the connected region at canvas screen coordinates. */
    @JvmStatic external fun colorDrop(x: Float, y: Float): Boolean
    @JvmStatic external fun setColor(argb: Int)
    @JvmStatic external fun getColor(): Int
    @JvmStatic external fun addRecent(argb: Int)
    @JvmStatic external fun recents(): IntArray
    /** 0 simetria, 1 grade, 2 dedo desenha, 3 papel visivel, 4 tinta em todas as camadas */
    @JvmStatic external fun setFlag(which: Int, on: Boolean)
    @JvmStatic external fun getFlag(which: Int): Boolean
    @JvmStatic external fun setPaperColor(argb: Int)

    // ---- pinceis ----
    @JvmStatic external fun brushGroups(source: Int): Array<String>
    @JvmStatic external fun brushesIn(source: Int, group: String, eraserOnly: Boolean): IntArray
    @JvmStatic external fun brushName(index: Int): String
    @JvmStatic external fun brushGroup(index: Int): String
    @JvmStatic external fun brushDescription(index: Int): String
    /** bit0 borracha, bit1 mistura, bit2 luz, bit3 animado, bit4 AnimBrush */
    @JvmStatic external fun brushFlags(index: Int): Int
    @JvmStatic external fun brushPreview(index: Int, w: Int, h: Int): IntArray?
    @JvmStatic external fun selectBrush(eraser: Boolean, index: Int)
    @JvmStatic external fun currentBrush(eraser: Boolean): Int
    /** which: 0 diametro, 1 opacidade, 2 dureza (-1 = do pincel), 3 suavizacao */
    @JvmStatic external fun getBrushValue(eraser: Boolean, which: Int): Float
    @JvmStatic external fun setBrushValue(eraser: Boolean, which: Int, value: Float)
    /** which: 0 tolerancia da tinta, 1 expandir (px), 2 tolerancia da selecao automatica */
    @JvmStatic external fun getFill(which: Int): Float
    @JvmStatic external fun setFill(which: Int, value: Float)

    // ---- selecao ----
    /** 0 laco, 1 retangulo, 2 elipse, 3 automatica */
    @JvmStatic external fun setSelMethod(method: Int)
    @JvmStatic external fun getSelMethod(): Int
    /** 0 novo, 1 somar, 2 tirar */
    @JvmStatic external fun setSelOp(op: Int)
    @JvmStatic external fun getSelOp(): Int
    /** 0 tudo, 1 inverter, 2 suavizar, 3 pintar, 4 limpar, 5 copiar para camada, 6 desmarcar */
    @JvmStatic external fun selAction(action: Int)
    @JvmStatic external fun beginTransform(copy: Boolean): Boolean
    @JvmStatic external fun applyTransform()
    @JvmStatic external fun cancelTransform()
    /** 0 livre, 1 uniforme, 2 perspectiva */
    @JvmStatic external fun setTransformMode(mode: Int)
    @JvmStatic external fun getTransformMode(): Int
    @JvmStatic external fun flipTransform(horizontal: Boolean)

    // ---- camadas ----
    @JvmStatic external fun layerCount(): Int
    @JvmStatic external fun activeLayer(): Int
    @JvmStatic external fun layerName(index: Int): String
    /** bit0 visivel, bit1 bloqueada, bit2 bloqueio de alfa */
    @JvmStatic external fun layerFlags(index: Int): Int
    @JvmStatic external fun layerOpacity(index: Int): Float
    @JvmStatic external fun layerBlend(index: Int): String
    @JvmStatic external fun layerThumb(index: Int, w: Int, h: Int): IntArray?
    /** 0 nova, 1 duplicar, 2 apagar, 3 mesclar, 4 subir, 5 descer, 6 limpar, 7 selecionar, 8 visivel, 9 bloquear,
     *  10 bloquear alfa, 11 modo de mistura, 12 opacidade, 13 iniciar edicao de opacidade */
    @JvmStatic external fun layerOp(op: Int, index: Int, value: Float)

    // ---- histórico nativo da timeline e dos clips ----
    @JvmStatic external fun studioSaveProject(path: String, snapshot: String): Boolean
    @JvmStatic external fun studioLoadProject(path: String): String?
    @JvmStatic external fun studioDeleteProjectFile(path: String): Boolean
    @JvmStatic external fun studioHistoryReset(snapshot: String)
    @JvmStatic external fun studioHistoryCommit(snapshot: String): Boolean
    @JvmStatic external fun studioHistoryUndo(): String?
    @JvmStatic external fun studioHistoryRedo(): String?
    @JvmStatic external fun studioHistoryCanUndo(): Boolean
    @JvmStatic external fun studioHistoryCanRedo(): Boolean
    @JvmStatic external fun studioHistoryClear()
}
