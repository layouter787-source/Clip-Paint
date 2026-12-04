#include "MeshDeformer.h"

namespace ClipPaint {
namespace {
inline float cross2(const Vec2& a, const Vec2& b, const Vec2& c) {
    return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
}

void samplePremultiplied(const Document& doc, const Layer& src,
                         float x, float y, float out[4]) {
    x -= 0.5f; y -= 0.5f;
    const int x0 = (int)std::floor(x), y0 = (int)std::floor(y);
    const float fx = x - x0, fy = y - y0;
    auto get = [&](int px, int py, int c) -> float {
        if (px < 0 || py < 0 || px >= doc.width() || py >= doc.height()) return 0.0f;
        const int tx = px / TILE, ty = py / TILE;
        const Tile* tile = src.tiles[(size_t)ty * doc.tilesX() + tx].get();
        if (!tile) return 0.0f;
        return (float)tile->px[((py % TILE) * TILE + (px % TILE)) * 4 + c];
    };
    for (int c = 0; c < 4; ++c) {
        const float a = get(x0, y0, c), b = get(x0 + 1, y0, c);
        const float d = get(x0, y0 + 1, c), e = get(x0 + 1, y0 + 1, c);
        const float top = a + (b - a) * fx;
        const float bottom = d + (e - d) * fx;
        out[c] = top + (bottom - top) * fy;
    }
}
}

bool activeLayerPixelBounds(const Document& doc, RectI& bounds) {
    bounds = RectI();
    if (doc.state.active < 0 || doc.state.active >= doc.layerCount()) return false;
    const Layer& layer = doc.activeLayer();
    int minX = doc.width(), minY = doc.height(), maxX = -1, maxY = -1;
    for (int ty = 0; ty < doc.tilesY(); ++ty) {
        for (int tx = 0; tx < doc.tilesX(); ++tx) {
            const Tile* tile = doc.readTile(layer, tx, ty);
            if (!tile) continue;
            const int tileW = std::min(TILE, doc.width() - tx * TILE);
            const int tileH = std::min(TILE, doc.height() - ty * TILE);
            for (int ly = 0; ly < tileH; ++ly) {
                for (int lx = 0; lx < tileW; ++lx) {
                    if (tile->px[(ly * TILE + lx) * 4 + 3] == 0) continue;
                    const int x = tx * TILE + lx, y = ty * TILE + ly;
                    minX = std::min(minX, x); minY = std::min(minY, y);
                    maxX = std::max(maxX, x); maxY = std::max(maxY, y);
                }
            }
        }
    }
    if (maxX < minX || maxY < minY) return false;
    bounds = RectI(minX, minY, maxX + 1, maxY + 1);
    return true;
}

bool deformLayerMesh(Document& doc, int layerIndex,
                     const std::vector<Vec2>& rest,
                     const std::vector<Vec2>& posed,
                     const std::vector<int>& triangles) {
    if (layerIndex < 0 || layerIndex >= doc.layerCount() ||
        rest.size() < 3 || rest.size() != posed.size() ||
        triangles.size() < 3 || triangles.size() % 3 != 0) return false;

    Layer& target = doc.state.layers[(size_t)layerIndex];
    if (target.locked) return false;
    for (int i : triangles) if (i < 0 || (size_t)i >= rest.size()) return false;

    bool changed = false;
    for (size_t i = 0; i < rest.size(); ++i) {
        if ((rest[i] - posed[i]).length() > 0.001f) { changed = true; break; }
    }
    if (!changed) return true;

    const Layer source = target; // tile snapshot: all samples read from the undeformed image
    const int W = doc.width(), H = doc.height();
    std::vector<TilePtr> warped((size_t)doc.tilesX() * doc.tilesY(), nullptr);

    for (size_t ti = 0; ti < triangles.size(); ti += 3) {
        const int ia = triangles[ti], ib = triangles[ti + 1], ic = triangles[ti + 2];
        const Vec2 a = posed[(size_t)ia], b = posed[(size_t)ib], c = posed[(size_t)ic];
        const float area = cross2(a, b, c);
        if (std::fabs(area) < 0.0001f) continue;

        const int x0 = clampi((int)std::floor(std::min(a.x, std::min(b.x, c.x))), 0, W);
        const int y0 = clampi((int)std::floor(std::min(a.y, std::min(b.y, c.y))), 0, H);
        const int x1 = clampi((int)std::ceil(std::max(a.x, std::max(b.x, c.x))), 0, W);
        const int y1 = clampi((int)std::ceil(std::max(a.y, std::max(b.y, c.y))), 0, H);
        if (x1 <= x0 || y1 <= y0) continue;

        const Vec2 ra = rest[(size_t)ia], rb = rest[(size_t)ib], rc = rest[(size_t)ic];
        for (int y = y0; y < y1; ++y) {
            for (int x = x0; x < x1; ++x) {
                const float px = x + 0.5f, py = y + 0.5f;
                const float w0 = ((b.y - c.y) * (px - c.x) + (c.x - b.x) * (py - c.y)) / area;
                const float w1 = ((c.y - a.y) * (px - c.x) + (a.x - c.x) * (py - c.y)) / area;
                const float w2 = 1.0f - w0 - w1;
                if (w0 < -0.0005f || w1 < -0.0005f || w2 < -0.0005f) continue;

                const float sx = ra.x * w0 + rb.x * w1 + rc.x * w2;
                const float sy = ra.y * w0 + rb.y * w1 + rc.y * w2;
                float sample[4];
                samplePremultiplied(doc, source, sx, sy, sample);
                if (sample[3] < 0.5f) continue;

                const int tx = x / TILE, ty = y / TILE;
                TilePtr& tile = warped[(size_t)ty * doc.tilesX() + tx];
                if (!tile) {
                    tile = std::make_shared<Tile>();
                    std::memset(tile->px, 0, sizeof(tile->px));
                    tile->version = nextTileVersion();
                }
                uint8_t* dst = tile->px + ((y % TILE) * TILE + (x % TILE)) * 4;
                const uint8_t alpha = (uint8_t)clampi((int)(sample[3] + 0.5f), 0, 255);
                dst[3] = alpha;
                for (int ch = 0; ch < 3; ++ch)
                    dst[ch] = (uint8_t)clampi((int)(sample[ch] + 0.5f), 0, alpha);
            }
        }
    }

    doc.pushUndo();
    target.tiles.swap(warped);
    doc.touch();
    return true;
}
} // namespace ClipPaint
