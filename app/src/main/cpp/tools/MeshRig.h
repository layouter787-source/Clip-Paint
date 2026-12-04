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
    bool generateGrid(float left, float top, float right, float bottom, float spacing);
    bool addPoint(float x, float y);
    bool moveVertex(int index, float x, float y);
    bool smudge(float x, float y, float dx, float dy, float radius, float strength);
    MeshSnapshot snapshot() const;
    bool replace(const std::vector<float>& vertices, const std::vector<int>& triangles);
    bool saveToFile(const std::string& path) const;
    bool loadFromFile(const std::string& path);
private:
    void triangulate();
    std::vector<Vec2> rest_;
    std::vector<Vec2> posed_;
    std::vector<int> triangles_;
};
}
