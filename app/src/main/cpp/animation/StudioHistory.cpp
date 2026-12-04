#include "StudioHistory.h"

#include <algorithm>
#include <utility>
#include <cstdio>
#include <string>
#include <sys/stat.h>
#include <cerrno>

namespace ClipPaint {

StudioHistory& StudioHistory::get() {
    static StudioHistory history;
    return history;
}

bool StudioHistory::saveProjectFile(const std::string& path, const std::string& state) {
    if (path.empty() || state.empty() || state.size() > kMaxSnapshotBytes) return false;

    const size_t slash = path.find_last_of('/');
    if (slash != std::string::npos && slash > 0) {
        const std::string directory = path.substr(0, slash);
        std::string current;
        for (size_t i = 0; i < directory.size(); ++i) {
            current.push_back(directory[i]);
            if (directory[i] == '/') ::mkdir(current.c_str(), 0755);
        }
        ::mkdir(directory.c_str(), 0755);
    }

    const std::string tempPath = path + ".tmp";
    FILE* file = std::fopen(tempPath.c_str(), "wb");
    if (!file) return false;
    const bool written = std::fwrite(state.data(), 1, state.size(), file) == state.size();
    const bool flushed = std::fflush(file) == 0;
    const bool closed = std::fclose(file) == 0;
    if (!written || !flushed || !closed) {
        std::remove(tempPath.c_str());
        return false;
    }
    if (std::rename(tempPath.c_str(), path.c_str()) != 0) {
        std::remove(tempPath.c_str());
        return false;
    }
    return true;
}

bool StudioHistory::loadProjectFile(const std::string& path, std::string& state) {
    if (path.empty()) return false;
    FILE* file = std::fopen(path.c_str(), "rb");
    if (!file) return false;
    if (std::fseek(file, 0, SEEK_END) != 0) {
        std::fclose(file);
        return false;
    }
    const long length = std::ftell(file);
    if (length <= 0 || static_cast<size_t>(length) > kMaxSnapshotBytes ||
        std::fseek(file, 0, SEEK_SET) != 0) {
        std::fclose(file);
        return false;
    }
    state.resize(static_cast<size_t>(length));
    const bool read = std::fread(state.data(), 1, state.size(), file) == state.size();
    std::fclose(file);
    if (!read) {
        state.clear();
        return false;
    }

    // This API reads text JSON only; mesh binary files are handled by MeshRig.
    const size_t first = state.find_first_not_of(" \t\r\n");
    if (first == std::string::npos || (state[first] != '{' && state[first] != '[')) {
        state.clear();
        return false;
    }
    return true;
}

bool StudioHistory::deleteProjectFile(const std::string& path) {
    if (path.empty()) return false;
    if (std::remove(path.c_str()) == 0) return true;
    return errno == ENOENT;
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

void StudioHistory::recordMeshAction() {
    std::lock_guard<std::mutex> lock(mutex_);
    undoOrder_.push_back(Mesh);
    redo_.clear();
    redoOrder_.clear();
    trimLocked();
}

void StudioHistory::completeMeshUndo() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (undoOrder_.empty() || undoOrder_.back() != Mesh) return;
    undoOrder_.pop_back();
    redoOrder_.push_back(Mesh);
}

void StudioHistory::completeMeshRedo() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (redoOrder_.empty() || redoOrder_.back() != Mesh) return;
    redoOrder_.pop_back();
    undoOrder_.push_back(Mesh);
}

void StudioHistory::forgetLastMeshAction() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!undoOrder_.empty() && undoOrder_.back() == Mesh) undoOrder_.pop_back();
}

void StudioHistory::forgetOldestMeshUndoAction() {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto it = std::find(undoOrder_.begin(), undoOrder_.end(), Mesh);
    if (it != undoOrder_.end()) undoOrder_.erase(it);
}

void StudioHistory::forgetOldestMeshRedoAction() {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto it = std::find(redoOrder_.begin(), redoOrder_.end(), Mesh);
    if (it != redoOrder_.end()) redoOrder_.erase(it);
}

void StudioHistory::clearMeshActions() {
    std::lock_guard<std::mutex> lock(mutex_);
    undoOrder_.erase(std::remove(undoOrder_.begin(), undoOrder_.end(), Mesh), undoOrder_.end());
    redoOrder_.erase(std::remove(redoOrder_.begin(), redoOrder_.end(), Mesh), redoOrder_.end());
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
