// Native mesh editing engine. Kotlin is a presentation/input adapter only.
#pragma once
#include "../core/Common.h"
#include <vector>

namespace ClipPaint {
struct MeshSnapshot {
    std::vector<Vec2> rest;
    std::vector<Vec2> posed;
    std::vector<int> triangles;
};

class MeshRigEngine {
public:
    static MeshRigEngine& get();
    void clear();
    void resetHistory();
    bool generateGrid(float left, float top, float right, float bottom, float spacing);
    bool addPoint(float x, float y);
    bool moveVertex(int index, float x, float y);
    bool smudge(float x, float y, float dx, float dy, float radius, float strength);
    MeshSnapshot snapshot() const;
    bool replace(const std::vector<float>& vertices, const std::vector<int>& triangles);
    bool saveToFile(const std::string& path) const;
    bool loadFromFile(const std::string& path);
    bool clearUndoable();
    void beginEdit();
    bool commitEdit();
    void cancelEdit();
    bool isEditing() const { return transactionActive_; }
    bool bindToCurrentPose();
    bool undo();
    bool redo();
private:
    void triangulate();
    void recordBeforeMutation();
    void storeUndoSnapshot(const MeshSnapshot& snapshot);
    void trimHistory();
    bool differs(const MeshSnapshot& a, const MeshSnapshot& b) const;
    std::vector<Vec2> rest_;
    std::vector<Vec2> posed_;
    std::vector<int> triangles_;
    std::vector<MeshSnapshot> undo_;
    std::vector<MeshSnapshot> redo_;
    MeshSnapshot transactionBefore_;
    bool transactionActive_ = false;
    bool transactionChanged_ = false;
};
}
