#include "mscan/uv_atlas.h"

#include <algorithm>
#include <cmath>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "UvAtlas";

}  // namespace

AtlasLayout unwrapTriangleAtlas(Mesh& mesh, const AtlasOptions& options) {
    AtlasLayout layout;
    if (mesh.empty()) return layout;

    const int size = std::max(128, options.textureSize);
    const uint32_t triangleCount = static_cast<uint32_t>(mesh.triangleCount());

    // Find the cell size that makes all slots fit: cells = ceil(sqrt(triangles)),
    // cellSize = floor(size / cells) rounded down to a power-friendly value.
    int cells = static_cast<int>(std::ceil(std::sqrt(static_cast<double>(triangleCount))));
    cells = std::max(1, cells);
    int cellSize = size / cells;
    // Keep a small power-of-two-ish granularity so the brick pattern is regular.
    cellSize = std::max(2, cellSize);
    const int padding = std::min(options.padding, cellSize / 4);
    const int drawable = cellSize - 2 * padding;
    if (drawable < 2) {
        MSCAN_LOG_WARN(kTag, "atlas too small for %u triangles at %dpx", triangleCount, size);
        return layout;
    }

    layout.textureSize = size;
    layout.cols = cells;
    layout.rows = cells;
    layout.cellSize = cellSize;
    layout.padding = padding;

    // Rebuild the geometry with duplicated vertices: 3 per triangle.
    Mesh unwrapped;
    unwrapped.positions.reserve(static_cast<size_t>(triangleCount) * 3);
    unwrapped.normals.reserve(static_cast<size_t>(triangleCount) * 3);
    unwrapped.colors.reserve(static_cast<size_t>(triangleCount) * 3);
    unwrapped.uvs.reserve(static_cast<size_t>(triangleCount) * 3);
    unwrapped.indices.reserve(static_cast<size_t>(triangleCount) * 3);

    const bool hasNormals = mesh.hasNormals();
    const bool hasColors = mesh.hasColors();
    const float invSize = 1.f / static_cast<float>(size);

    for (uint32_t t = 0; t < triangleCount; ++t) {
        const int cellX = static_cast<int>(t) % layout.cols * cellSize + padding;
        const int cellY = static_cast<int>(t) / layout.cols * cellSize + padding;
        const int drawW = drawable;
        const int drawH = drawable;

        // Place the triangle inside its slot (a shrunken copy keeps gutters free
        // of bleeding). UVs point "up" in texture space, pixels are top-down, so
        // the v axis is flipped here once.
        const Vec2 slotUv[3] = {
            {static_cast<float>(cellX + 1) * invSize,
             1.f - static_cast<float>(cellY + drawH - 1) * invSize},
            {static_cast<float>(cellX + drawW - 1) * invSize,
             1.f - static_cast<float>(cellY + drawH - 1) * invSize},
            {static_cast<float>(cellX + drawW / 2) * invSize,
             1.f - static_cast<float>(cellY + 1) * invSize},
        };

        for (int k = 0; k < 3; ++k) {
            const uint32_t src = mesh.indices[static_cast<size_t>(t) * 3 + static_cast<size_t>(k)];
            unwrapped.indices.push_back(static_cast<uint32_t>(unwrapped.positions.size()));
            unwrapped.positions.push_back(mesh.positions[src]);
            if (hasNormals) unwrapped.normals.push_back(mesh.normals[src]);
            if (hasColors) unwrapped.colors.push_back(mesh.colors[src]);
            unwrapped.uvs.push_back(slotUv[k]);
        }
    }

    if (!hasNormals) unwrapped.computeNormals();
    mesh = std::move(unwrapped);
    MSCAN_LOG_INFO(kTag, "atlas %dx%d, %d cells of %dpx for %u triangles",
                   size, size, layout.cols, layout.cellSize, triangleCount);
    return layout;
}

void unwrapPlanarProjection(Mesh& mesh, float texelsPerMetre) {
    const Bounds3 b = mesh.bounds();
    if (!b.valid()) return;
    const Vec3 s = b.size();
    // Project on the plane with the largest area available.
    int drop = 2;
    if (s.x * s.y >= s.y * s.z && s.x * s.y >= s.x * s.z) drop = 2;
    else if (s.y * s.z >= s.x * s.z) drop = 0;
    else drop = 1;

    const float extent = std::max({s.x, s.y, s.z});
    const float scale = extent > 0.f ? texelsPerMetre / 1024.f / extent : 1.f;
    mesh.uvs.resize(mesh.positions.size());
    for (size_t i = 0; i < mesh.positions.size(); ++i) {
        const Vec3 p = mesh.positions[i] - b.min;
        float u = 0.f, v = 0.f;
        if (drop == 2) { u = p.x; v = p.y; }
        else if (drop == 0) { u = p.z; v = p.y; }
        else { u = p.x; v = p.z; }
        mesh.uvs[i] = Vec2(std::fmod(u * scale, 1.f), std::fmod(v * scale, 1.f));
    }
}

Vec3 atlasUvToWorldDirection(const AtlasLayout& layout, const Vec2& uv) {
    (void)layout;
    return Vec3(uv.x, 1.f - uv.y, 0.f);
}

}  // namespace mscan
