#include "KeyframeEngine.h"

#include <algorithm>
#include <cmath>
#include <iterator>

namespace ClipPaint {
namespace {

bool finitePose(const AnimationPose& p) {
    return std::isfinite(p.x) && std::isfinite(p.y) && std::isfinite(p.scale) &&
           std::isfinite(p.rotation) && std::isfinite(p.opacity);
}

float lerp(float a, float b, float t) {
    return a + (b - a) * t;
}

float shortestRotation(float from, float to) {
    float delta = std::fmod(to - from, 360.0f);
    if (delta > 180.0f) delta -= 360.0f;
    if (delta < -180.0f) delta += 360.0f;
    return delta;
}

} // namespace

KeyframeEngine& KeyframeEngine::get() {
    static KeyframeEngine engine;
    return engine;
}

void KeyframeEngine::clearAll() {
    std::lock_guard<std::mutex> lock(mutex_);
    clips_.clear();
}

void KeyframeEngine::clearClip(int64_t clipId) {
    std::lock_guard<std::mutex> lock(mutex_);
    clips_.erase(clipId);
}

void KeyframeEngine::setBasePose(int64_t clipId, const AnimationPose& pose) {
    if (!finitePose(pose)) return;
    std::lock_guard<std::mutex> lock(mutex_);
    clips_[clipId].base = pose;
}

void KeyframeEngine::setKeyframe(int64_t clipId, int frame, const AnimationPose& pose) {
    if (frame < 0 || !finitePose(pose)) return;
    std::lock_guard<std::mutex> lock(mutex_);
    clips_[clipId].keys[frame] = pose;
}

bool KeyframeEngine::replaceClip(int64_t clipId, const AnimationPose& base,
                                 const std::vector<int>& frames,
                                 const std::vector<AnimationPose>& poses) {
    if (!finitePose(base) || frames.size() != poses.size() || frames.size() > 20000) {
        return false;
    }

    std::map<int, AnimationPose> replacement;
    for (size_t i = 0; i < frames.size(); ++i) {
        if (frames[i] < 0 || !finitePose(poses[i])) return false;
        replacement.insert_or_assign(frames[i], poses[i]);
    }

    std::lock_guard<std::mutex> lock(mutex_);
    ClipState& clip = clips_[clipId];
    clip.base = base;
    clip.keys = std::move(replacement);
    return true;
}

void KeyframeEngine::removeKeyframe(int64_t clipId, int frame) {
    std::lock_guard<std::mutex> lock(mutex_);
    auto it = clips_.find(clipId);
    if (it == clips_.end()) return;
    it->second.keys.erase(frame);
    if (it->second.keys.empty() && it->second.base.x == 0.0f && it->second.base.y == 0.0f &&
        it->second.base.scale == 1.0f && it->second.base.rotation == 0.0f && it->second.base.opacity == 1.0f) {
        clips_.erase(it);
    }
}

AnimationPose KeyframeEngine::evaluate(int64_t clipId, int frame) const {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto clipIt = clips_.find(clipId);
    if (clipIt == clips_.end()) return AnimationPose{};

    const AnimationPose& base = clipIt->second.base;
    const auto& keys = clipIt->second.keys;
    if (keys.empty()) return base;
    if (frame < 0) return base;
    const auto after = keys.lower_bound(frame);
    if (after == keys.end()) return std::prev(keys.end())->second;
    if (after->first == frame) return after->second;
    // Before the first keyframe, preserve the clip's base transform rather
    // than jumping early to the first animated pose.
    if (after == keys.begin()) return base;

    const auto before = std::prev(after);
    const int span = after->first - before->first;
    if (span <= 0) return before->second;
    const float t = std::clamp(static_cast<float>(frame - before->first) / static_cast<float>(span), 0.0f, 1.0f);

    const AnimationPose& a = before->second;
    const AnimationPose& b = after->second;
    AnimationPose out;
    out.x = lerp(a.x, b.x, t);
    out.y = lerp(a.y, b.y, t);
    out.scale = lerp(a.scale, b.scale, t);
    out.rotation = a.rotation + shortestRotation(a.rotation, b.rotation) * t;
    out.opacity = std::clamp(lerp(a.opacity, b.opacity, t), 0.0f, 1.0f);
    return out;
}

} // namespace ClipPaint
