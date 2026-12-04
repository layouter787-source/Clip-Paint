#include <jni.h>

#include "TimelineEngine.h"

using namespace ClipPaint;

extern "C" JNIEXPORT void JNICALL
Java_com_clippaint_Native_timelineReset(JNIEnv*, jclass, jint frame) {
    TimelineEngine::get().reset(static_cast<int>(frame));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_clippaint_Native_timelineAdvance(JNIEnv*, jclass, jint duration, jint fps, jlong elapsedNanos) {
    return static_cast<jint>(TimelineEngine::get().advance(
        static_cast<int>(duration),
        static_cast<int>(fps),
        static_cast<int64_t>(elapsedNanos)
    ));
}
