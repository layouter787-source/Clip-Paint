// Clip Paint mesh deformation base.
#pragma once
#include "../layers/Document.h"

namespace ClipPaint {
bool deformLayerMesh(Document& doc, int layerIndex,
                     const std::vector<Vec2>& rest,
                     const std::vector<Vec2>& posed,
                     const std::vector<int>& triangles);
bool activeLayerPixelBounds(const Document& doc, RectI& bounds);
}
