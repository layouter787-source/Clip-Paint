#include <jni.h>

#include "KeyframeEngine.h"

#include <cmath>
#include <new>
#include <vector>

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
Java_com_clippaint_Native_animationSetBasePose(JNIEnv*, jclass, jlong clipId,
                                                jfloat x, jfloat y, jfloat scale,
                                                jfloat rotation, jfloat opacity) {
    KeyframeEngine::get().setBasePose(static_cast<int64_t>(clipId), makePose(x, y, scale, rotation, opacity));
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

extern "C" JNIEXPORT jboolean JNICALL
Java_com_clippaint_Native_animationReplaceClip(JNIEnv* env, jclass, jlong clipId,
                                                jfloat baseX, jfloat baseY, jfloat baseScale,
                                                jfloat baseRotation, jfloat baseOpacity,
                                                jintArray frames, jfloatArray packedPoses) {
    if (!frames || !packedPoses) return JNI_FALSE;

    const jsize count = env->GetArrayLength(frames);
    if (count < 0 || count > 20000 || env->GetArrayLength(packedPoses) != count * 5) {
        return JNI_FALSE;
    }

    try {
        std::vector<jint> rawFrames(static_cast<size_t>(count));
        std::vector<jfloat> rawPoses(static_cast<size_t>(count) * 5);
        if (count > 0) {
            env->GetIntArrayRegion(frames, 0, count, rawFrames.data());
            if (env->ExceptionCheck()) return JNI_FALSE;
            env->GetFloatArrayRegion(packedPoses, 0, count * 5, rawPoses.data());
            if (env->ExceptionCheck()) return JNI_FALSE;
        }

        std::vector<int> nativeFrames;
        std::vector<AnimationPose> nativePoses;
        nativeFrames.reserve(static_cast<size_t>(count));
        nativePoses.reserve(static_cast<size_t>(count));
        for (jsize i = 0; i < count; ++i) {
            const size_t offset = static_cast<size_t>(i) * 5;
            nativeFrames.push_back(static_cast<int>(rawFrames[static_cast<size_t>(i)]));
            nativePoses.push_back(makePose(rawPoses[offset], rawPoses[offset + 1],
                rawPoses[offset + 2], rawPoses[offset + 3], rawPoses[offset + 4]));
        }

        const AnimationPose base = makePose(baseX, baseY, baseScale, baseRotation, baseOpacity);
        return KeyframeEngine::get().replaceClip(static_cast<int64_t>(clipId), base,
            nativeFrames, nativePoses) ? JNI_TRUE : JNI_FALSE;
    } catch (const std::bad_alloc&) {
        return JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_clippaint_Native_animationEvaluatePose(JNIEnv* env, jclass, jlong clipId, jint frame,
                                                 jfloatArray outPose) {
    if (!outPose || env->GetArrayLength(outPose) < 5) return JNI_FALSE;
    const AnimationPose pose = KeyframeEngine::get().evaluate(static_cast<int64_t>(clipId),
        static_cast<int>(frame));
    const jfloat values[5] = {pose.x, pose.y, pose.scale, pose.rotation, pose.opacity};
    env->SetFloatArrayRegion(outPose, 0, 5, values);
    return env->ExceptionCheck() ? JNI_FALSE : JNI_TRUE;
}
