#pragma once
// UV unwrapping for scanned meshes.
//
// Scanned geometry has no authored UVs, so we generate a triangle-atlas
// ("lightmap" style) layout: every triangle is rasterised into a regular grid
// of slots, its 3 UV coordinates written to the mesh, and the same layout is
// re-used by the texture baker to splat keyframe colours.

#include <cstdint>
#include <vector>

#include "mscan/mesh.h"

namespace mscan {

struct AtlasOptions {
    int textureSize = 2048;      // square atlas
    int padding = 2;             // texels of gutter between islands
    bool triplanarFallback = true;
};

struct AtlasLayout {
    int textureSize = 0;
    int cols = 0;
    int rows = 0;
    int cellSize = 0;
    int padding = 0;
    // Triangle t occupies the rect starting at (cellX(t), cellY(t)) with size cellSize.
    int cellX(uint32_t triangleIndex) const {
        return static_cast<int>(triangleIndex) % cols * cellSize;
    }
    int cellY(uint32_t triangleIndex) const {
        return static_cast<int>(triangleIndex) / cols * cellSize;
    }
    bool valid() const { return textureSize > 0 && cols > 0 && cellSize > 0; }
};

// Writes mesh.uvs (one UV per vertex; triangle corners are duplicated so that
// each triangle gets a private region) and returns the atlas layout.
//
// Vertex duplication means indices are rewritten as well.
AtlasLayout unwrapTriangleAtlas(Mesh& mesh, const AtlasOptions& options);

// Non-atlas fallback: triplanar-style planar projection on the dominant axis.
void unwrapPlanarProjection(Mesh& mesh, float texelsPerMetre = 256.f);

// Converts the atlas UV back to a world position (used by debug gizmos).
Vec3 atlasUvToWorldDirection(const AtlasLayout& layout, const Vec2& uv);

}  // namespace mscan
