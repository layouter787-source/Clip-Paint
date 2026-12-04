#pragma once

#include <cstdint>
#include <mutex>

namespace ClipPaint {

// High precision animation playhead. It accumulates elapsed time instead of
// assuming that every Android Handler callback arrives exactly on schedule.
class TimelineEngine {
public:
    static TimelineEngine& get();
    void reset(int frame);
    int advance(int duration, int fps, int64_t elapsedNanos);

private:
    std::mutex mutex_;
    double playhead_ = 0.0;
};

} // namespace ClipPaint
