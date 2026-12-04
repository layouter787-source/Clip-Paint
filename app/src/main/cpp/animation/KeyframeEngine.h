#pragma once

#include <cstdint>
#include <map>
#include <mutex>
#include <unordered_map>

namespace ClipPaint {

struct AnimationPose {
    float x = 0.0f;
    float y = 0.0f;
    float scale = 1.0f;
    float rotation = 0.0f;
    float opacity = 1.0f;
};

class KeyframeEngine {
public:
    static KeyframeEngine& get();

    void clearAll();
    void clearClip(int64_t clipId);
    void setKeyframe(int64_t clipId, int frame, const AnimationPose& pose);
    void removeKeyframe(int64_t clipId, int frame);
    AnimationPose evaluate(int64_t clipId, int frame, const AnimationPose& base) const;

private:
    mutable std::mutex mutex_;
    std::unordered_map<int64_t, std::map<int, AnimationPose>> clips_;
};

} // namespace ClipPaint
