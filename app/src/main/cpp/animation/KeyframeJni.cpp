#include <jni.h>

#include "KeyframeEngine.h"

#include <cmath>

using namespace ClipPaint;

namespace {
AnimationPose makePose(jfloat x, jfloat y, jfloat scale, jfloat rotation, jfloat opacity) {
    AnimationPose p;
    p.x = x; p.y = y; p.scale = scale; p.rotation = rotation; p.opacity = opacity;
    return p;
}
}

extern "C" JNIEXPORT void JNICALL
Java_com_clippaint_Native_animationClearAll(JNIEnv*, jclass) {
    KeyframeEngine::get().clearAll();
}

extern "C" JNIEXPORT void JNICALL
Java_com_clippaint_Native_animationClearClip(JNIEnv*, jclass, jlong clipId) {
    KeyframeEngine::get().clearClip(static_cast<int64_t>(clipId));
}

extern "C" JNIEXPORT void JNICALL
Java_com_clippaint_Native_animationSetKeyframe(JNIEnv*, jclass, jlong clipId, jint frame,
                                                jfloat x, jfloat y, jfloat scale,
                                                jfloat rotation, jfloat opacity) {
    KeyframeEngine::get().setKeyframe(static_cast<int64_t>(clipId), static_cast<int>(frame),
        makePose(x, y, scale, rotation, opacity));
}

extern "C" JNIEXPORT void JNICALL
Java_com_clippaint_Native_animationRemoveKeyframe(JNIEnv*, jclass, jlong clipId, jint frame) {
    KeyframeEngine::get().removeKeyframe(static_cast<int64_t>(clipId), static_cast<int>(frame));
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_clippaint_Native_animationEvaluatePose(JNIEnv* env, jclass, jlong clipId, jint frame,
                                                 jfloat baseX, jfloat baseY, jfloat baseScale,
                                                 jfloat baseRotation, jfloat baseOpacity) {
    const AnimationPose base = makePose(baseX, baseY, baseScale, baseRotation, baseOpacity);
    const AnimationPose pose = KeyframeEngine::get().evaluate(static_cast<int64_t>(clipId),
        static_cast<int>(frame), base);
    jfloat values[5] = {pose.x, pose.y, pose.scale, pose.rotation, pose.opacity};
    jfloatArray result = env->NewFloatArray(5);
    if (result) env->SetFloatArrayRegion(result, 0, 5, values);
    return result;
}
