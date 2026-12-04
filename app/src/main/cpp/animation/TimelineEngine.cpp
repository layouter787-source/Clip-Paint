#include "TimelineEngine.h"

#include <algorithm>
#include <cmath>

namespace ClipPaint {

TimelineEngine& TimelineEngine::get() {
    static TimelineEngine instance;
    return instance;
}

void TimelineEngine::reset(int frame) {
    std::lock_guard<std::mutex> lock(mutex_);
    playhead_ = static_cast<double>(std::max(0, frame));
}

int TimelineEngine::advance(int duration, int fps, int64_t elapsedNanos) {
    std::lock_guard<std::mutex> lock(mutex_);

    const int safeDuration = std::clamp(duration, 1, 200000);
    const int safeFps = std::clamp(fps, 1, 120);
    // Ignore implausibly large gaps (for example, process suspension). The
    // Activity resets the clock when playback starts again.
    const int64_t safeElapsed = std::clamp<int64_t>(elapsedNanos, 0, 2000000000LL);

    playhead_ += (static_cast<double>(safeElapsed) / 1000000000.0) * safeFps;
    playhead_ = std::fmod(playhead_, static_cast<double>(safeDuration));
    if (playhead_ < 0.0) playhead_ += safeDuration;

    int frame = static_cast<int>(std::floor(playhead_));
    return std::clamp(frame, 0, safeDuration - 1);
}

} // namespace ClipPaint
