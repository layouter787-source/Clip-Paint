#pragma once

#include <cstddef>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

namespace ClipPaint {

// The native router orders timeline and raster actions in one undo/redo stream.
// Timeline snapshots are bounded; raster pixels remain in Document's COW history.
class StudioHistory {
public:
    enum Action : uint8_t { None = 0, Studio = 1, Raster = 2, Mesh = 3 };

    static StudioHistory& get();
    static bool saveProjectFile(const std::string& path, const std::string& state);
    static bool loadProjectFile(const std::string& path, std::string& state);
    static bool deleteProjectFile(const std::string& path);
    void reset(std::string state);
    void clear();

    bool commit(std::string state);
    bool undo(std::string& outState);
    bool redo(std::string& outState);

    void recordRasterAction();
    void forgetLastRasterAction();
    void forgetOldestRasterAction();
    void clearRasterActions();
    void completeRasterUndo();
    void completeRasterRedo();
    void recordMeshAction();
    void completeMeshUndo();
    void completeMeshRedo();
    void forgetLastMeshAction();
    void forgetOldestMeshUndoAction();
    void forgetOldestMeshRedoAction();
    void clearMeshActions();

    Action lastUndoAction() const;
    Action lastRedoAction() const;
    bool canUndo() const;
    bool canRedo() const;

private:
    void trimLocked();
    size_t bytesLocked() const;

    static constexpr size_t kMaxSnapshots = 1024;
    static constexpr size_t kMaxBytes = 32ULL * 1024ULL * 1024ULL;
    static constexpr size_t kMaxSnapshotBytes = 8ULL * 1024ULL * 1024ULL;

    mutable std::mutex mutex_;
    std::string current_;
    std::vector<std::string> undo_;
    std::vector<std::string> redo_;
    std::vector<Action> undoOrder_;
    std::vector<Action> redoOrder_;
};

} // namespace ClipPaint
