#include "StudioHistory.h"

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
}

size_t StudioHistory::bytesLocked() const {
    size_t total = current_.size();
    for (const auto& item : undo_) total += item.size();
    for (const auto& item : redo_) total += item.size();
    return total;
}

void StudioHistory::trimLocked() {
    while ((undo_.size() + redo_.size() > kMaxSnapshots ||
            bytesLocked() > kMaxBytes) && !undo_.empty()) {
        undo_.erase(undo_.begin());
    }
    while ((undo_.size() + redo_.size() > kMaxSnapshots ||
            bytesLocked() > kMaxBytes) && !redo_.empty()) {
        redo_.erase(redo_.begin());
    }
}

bool StudioHistory::commit(std::string state) {
    if (state.empty() || state.size() > kMaxSnapshotBytes) return false;
    std::lock_guard<std::mutex> lock(mutex_);
    if (state == current_) return false;
    if (!current_.empty()) undo_.push_back(std::move(current_));
    current_ = std::move(state);
    redo_.clear();
    trimLocked();
    return true;
}

bool StudioHistory::undo(std::string& outState) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (undo_.empty()) return false;
    redo_.push_back(std::move(current_));
    current_ = std::move(undo_.back());
    undo_.pop_back();
    outState = current_;
    trimLocked();
    return true;
}

bool StudioHistory::redo(std::string& outState) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (redo_.empty()) return false;
    undo_.push_back(std::move(current_));
    current_ = std::move(redo_.back());
    redo_.pop_back();
    outState = current_;
    trimLocked();
    return true;
}

bool StudioHistory::canUndo() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return !undo_.empty();
}

bool StudioHistory::canRedo() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return !redo_.empty();
}

} // namespace ClipPaint
