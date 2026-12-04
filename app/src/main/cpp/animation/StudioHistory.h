#pragma once

#include <cstddef>
#include <mutex>
#include <string>
#include <vector>

namespace ClipPaint {

// Bounded history for animation-studio project snapshots. Canvas raster history
// remains in Document; this stack stores timeline, clip, exposure and keyframe state.
class StudioHistory {
public:
    static StudioHistory& get();
    void reset(std::string state);
    bool commit(std::string state);
    bool undo(std::string& outState);
    bool redo(std::string& outState);
    bool canUndo() const;
    bool canRedo() const;

private:
    void trimLocked();
    size_t bytesLocked() const;

    static constexpr size_t kMaxSnapshots = 64;
    static constexpr size_t kMaxBytes = 32ULL * 1024ULL * 1024ULL;
    static constexpr size_t kMaxSnapshotBytes = 8ULL * 1024ULL * 1024ULL;

    mutable std::mutex mutex_;
    std::string current_;
    std::vector<std::string> undo_;
    std::vector<std::string> redo_;
};

} // namespace ClipPaint
