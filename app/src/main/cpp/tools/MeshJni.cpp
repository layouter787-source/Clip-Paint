#include <jni.h>
#include <vector>

#include "core/Engine.h"
#include "tools/MeshDeformer.h"

using namespace ClipPaint;

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_clippaint_Native_screenToDoc(JNIEnv* env, jclass, jfloat x, jfloat y) {
    Engine& engine = Engine::get();
    Vec2 p;
    {
        std::lock_guard<std::mutex> guard(engine.mtx);
        p = engine.ed.view.toDoc(Vec2(x, y));
    }
    jfloat values[2] = {p.x, p.y};
    jfloatArray out = env->NewFloatArray(2);
    if (out) env->SetFloatArrayRegion(out, 0, 2, values);
    return out;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_clippaint_Native_docToScreen(JNIEnv* env, jclass, jfloat x, jfloat y) {
    Engine& engine = Engine::get();
    Vec2 p;
    {
        std::lock_guard<std::mutex> guard(engine.mtx);
        p = engine.ed.view.toScreen(Vec2(x, y));
    }
    jfloat values[2] = {p.x, p.y};
    jfloatArray out = env->NewFloatArray(2);
    if (out) env->SetFloatArrayRegion(out, 0, 2, values);
    return out;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_clippaint_Native_activeLayerBounds(JNIEnv* env, jclass) {
    Engine& engine = Engine::get();
    RectI bounds;
    bool ok = false;
    {
        std::lock_guard<std::mutex> guard(engine.mtx);
        ok = activeLayerPixelBounds(engine.ed.doc, bounds);
    }
    jfloat values[4] = {
        ok ? (float)bounds.x0 : -1.0f,
        ok ? (float)bounds.y0 : -1.0f,
        ok ? (float)bounds.x1 : -1.0f,
        ok ? (float)bounds.y1 : -1.0f
    };
    jfloatArray out = env->NewFloatArray(4);
    if (out) env->SetFloatArrayRegion(out, 0, 4, values);
    return out;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_clippaint_Native_deformActiveLayer(JNIEnv* env, jclass,
                                             jfloatArray restArray,
                                             jfloatArray posedArray,
                                             jintArray triangleArray) {
    if (!restArray || !posedArray || !triangleArray) return JNI_FALSE;
    const jsize restLength = env->GetArrayLength(restArray);
    const jsize posedLength = env->GetArrayLength(posedArray);
    const jsize triangleLength = env->GetArrayLength(triangleArray);
    if (restLength < 6 || restLength != posedLength || restLength % 2 != 0 ||
        triangleLength < 3 || triangleLength % 3 != 0) return JNI_FALSE;

    std::vector<jfloat> restRaw((size_t)restLength), posedRaw((size_t)posedLength);
    std::vector<jint> triangleRaw((size_t)triangleLength);
    env->GetFloatArrayRegion(restArray, 0, restLength, restRaw.data());
    env->GetFloatArrayRegion(posedArray, 0, posedLength, posedRaw.data());
    env->GetIntArrayRegion(triangleArray, 0, triangleLength, triangleRaw.data());
    if (env->ExceptionCheck()) return JNI_FALSE;

    std::vector<Vec2> rest, posed;
    rest.reserve((size_t)restLength / 2);
    posed.reserve((size_t)posedLength / 2);
    for (jsize i = 0; i < restLength; i += 2) {
        rest.emplace_back(restRaw[(size_t)i], restRaw[(size_t)i + 1]);
        posed.emplace_back(posedRaw[(size_t)i], posedRaw[(size_t)i + 1]);
    }
    std::vector<int> triangles(triangleRaw.begin(), triangleRaw.end());

    Engine& engine = Engine::get();
    bool ok = false;
    {
        std::lock_guard<std::mutex> guard(engine.mtx);
        ok = deformLayerMesh(engine.ed.doc, engine.ed.doc.state.active, rest, posed, triangles);
    }
    if (ok) engine.requestRender();
    return ok ? JNI_TRUE : JNI_FALSE;
}
