#include "StudioHistory.h"

#include <algorithm>
#include <utility>

namespace ClipPaint {

StudioHistory& StudioHistory::get() {
    static StudioHistory history;
    return history;
}

void StudioHistory::reset(std::string state) {
    std::lock_guard<std::mutex> lock(mutex_);
    current_ = std::move(state);
    undo_.clear();
    redo_.clear();
    undoOrder_.clear();
    redoOrder_.clear();
}

void StudioHistory::clear() {
    reset({});
}

size_t StudioHistory::bytesLocked() const {
    size_t total = current_.size();
    for (const auto& item : undo_) total += item.size();
    for (const auto& item : redo_) total += item.size();
    return total;
}

void StudioHistory::trimLocked() {
    while (undoOrder_.size() + redoOrder_.size() > kMaxSnapshots) {
        if (!undoOrder_.empty()) {
            const Action oldest = undoOrder_.front();
            undoOrder_.erase(undoOrder_.begin());
            if (oldest == Studio && !undo_.empty()) undo_.erase(undo_.begin());
        } else if (!redoOrder_.empty()) {
            const Action oldest = redoOrder_.front();
            redoOrder_.erase(redoOrder_.begin());
            if (oldest == Studio && !redo_.empty()) redo_.erase(redo_.begin());
        }
    }

    while (bytesLocked() > kMaxBytes && !undo_.empty()) {
        const auto it = std::find(undoOrder_.begin(), undoOrder_.end(), Studio);
        if (it == undoOrder_.end()) break;
        undoOrder_.erase(it);
        undo_.erase(undo_.begin());
    }

    while (bytesLocked() > kMaxBytes && !redo_.empty()) {
        const auto it = std::find(redoOrder_.begin(), redoOrder_.end(), Studio);
        if (it == redoOrder_.end()) break;
        redoOrder_.erase(it);
        redo_.erase(redo_.begin());
    }
}

bool StudioHistory::commit(std::string state) {
    if (state.empty() || state.size() > kMaxSnapshotBytes) return false;
    std::lock_guard<std::mutex> lock(mutex_);
    if (state == current_) return false;
    if (!current_.empty()) {
        undo_.push_back(std::move(current_));
        undoOrder_.push_back(Studio);
    }
    current_ = std::move(state);
    redo_.clear();
    redoOrder_.clear();
    trimLocked();
    return true;
}

bool StudioHistory::undo(std::string& outState) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (undoOrder_.empty() || undoOrder_.back() != Studio || undo_.empty()) return false;
    redo_.push_back(std::move(current_));
    current_ = std::move(undo_.back());
    undo_.pop_back();
    undoOrder_.pop_back();
    redoOrder_.push_back(Studio);
    outState = current_;
    trimLocked();
    return true;
}

bool StudioHistory::redo(std::string& outState) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (redoOrder_.empty() || redoOrder_.back() != Studio || redo_.empty()) return false;
    undo_.push_back(std::move(current_));
    current_ = std::move(redo_.back());
    redo_.pop_back();
    redoOrder_.pop_back();
    undoOrder_.push_back(Studio);
    outState = current_;
    trimLocked();
    return true;
}

void StudioHistory::recordRasterAction() {
    std::lock_guard<std::mutex> lock(mutex_);
    undoOrder_.push_back(Raster);
    redo_.clear();
    redoOrder_.clear();
    trimLocked();
}

void StudioHistory::forgetLastRasterAction() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!undoOrder_.empty() && undoOrder_.back() == Raster) undoOrder_.pop_back();
}

void StudioHistory::forgetOldestRasterAction() {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto it = std::find(undoOrder_.begin(), undoOrder_.end(), Raster);
    if (it != undoOrder_.end()) undoOrder_.erase(it);
}

void StudioHistory::clearRasterActions() {
    std::lock_guard<std::mutex> lock(mutex_);
    undoOrder_.erase(std::remove(undoOrder_.begin(), undoOrder_.end(), Raster), undoOrder_.end());
    redoOrder_.erase(std::remove(redoOrder_.begin(), redoOrder_.end(), Raster), redoOrder_.end());
}

void StudioHistory::completeRasterUndo() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (undoOrder_.empty() || undoOrder_.back() != Raster) return;
    undoOrder_.pop_back();
    redoOrder_.push_back(Raster);
}

void StudioHistory::completeRasterRedo() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (redoOrder_.empty() || redoOrder_.back() != Raster) return;
    redoOrder_.pop_back();
    undoOrder_.push_back(Raster);
}

StudioHistory::Action StudioHistory::lastUndoAction() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return undoOrder_.empty() ? None : undoOrder_.back();
}

StudioHistory::Action StudioHistory::lastRedoAction() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return redoOrder_.empty() ? None : redoOrder_.back();
}

bool StudioHistory::canUndo() const {
    return lastUndoAction() != None;
}

bool StudioHistory::canRedo() const {
    return lastRedoAction() != None;
}

} // namespace ClipPaint
