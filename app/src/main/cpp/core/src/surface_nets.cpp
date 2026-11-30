#include "mscan/surface_nets.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <unordered_map>
#include <unordered_set>
#include <vector>

#include "mscan/log.h"
#include "mscan/tsdf_volume.h"

namespace mscan {
namespace {

// Corner index c = x | y<<1 | z<<2 of a unit cell; edges as corner pairs.
constexpr int kEdgeCorners[12][2] = {
    {0, 1}, {2, 3}, {4, 5}, {6, 7},  // x-aligned
    {0, 2}, {1, 3}, {4, 6}, {5, 7},  // y-aligned
    {0, 4}, {1, 5}, {2, 6}, {3, 7},  // z-aligned
};

// Four cells sharing an edge, as offsets from the cell whose min corner is the
// edge origin (corner index 0 of that cell).
// Rule: with the edge running along axis A, the four cells are the two cells on
// either side of the edge in each of the other two axes, and all share the same
// min corner along A (i.e. offset 0 on A). Concretely for an edge at fixed
// (y0,z0) along x the cells vary over y in {0,-1} and z in {0,-1}.
constexpr int kEdgeCells[12][4][3] = {
    // x-aligned edges: offset 0 in x, cells at y in {0,-1} and z in {0,-1}.
    {{0, 0, 0}, {0, -1, 0}, {0, -1, -1}, {0, 0, -1}},  // e0: corners 0-1 (y0 z0)
    {{0, 0, -1}, {0, -1, -1}, {0, -1, 0}, {0, 0, 0}},  // e1: corners 2-3 (y1 z0)
    {{0, 0, 0}, {0, -1, 0}, {0, -1, -1}, {0, 0, -1}},  // e2: corners 4-5 (y0 z1)
    {{0, 0, -1}, {0, -1, -1}, {0, -1, 0}, {0, 0, 0}},  // e3: corners 6-7 (y1 z1)
    // y-aligned edges: offset 0 in y, cells at x in {0,-1} and z in {0,-1}.
    {{0, 0, 0}, {-1, 0, 0}, {-1, 0, -1}, {0, 0, -1}},  // e4: corners 0-2 (x0 z0)
    {{0, 0, -1}, {1, 0, -1}, {1, 0, 0}, {0, 0, 0}},    // e5: corners 1-3 (x1 z0)
    {{0, 0, 0}, {-1, 0, 0}, {-1, 0, -1}, {0, 0, -1}},  // e6: corners 4-6 (x0 z1)
    {{0, 0, -1}, {1, 0, -1}, {1, 0, 0}, {0, 0, 0}},    // e7: corners 5-7 (x1 z1)
    // z-aligned edges: offset 0 in z, cells at x in {0,-1} and y in {0,-1}.
    {{0, 0, 0}, {-1, 0, 0}, {-1, -1, 0}, {0, -1, 0}},  // e8: corners 0-4 (x0 y0)
    {{0, -1, 0}, {1, -1, 0}, {1, 0, 0}, {0, 0, 0}},    // e9: corners 1-5 (x1 y0)
    {{0, 0, 0}, {-1, 0, 0}, {-1, -1, 0}, {0, -1, 0}},  // e10: corners 2-6 (x0 y1)
    {{0, -1, 0}, {1, -1, 0}, {1, 0, 0}, {0, 0, 0}},    // e11: corners 3-7 (x1 y1)
};

struct CellKey {
    int32_t x = 0, y = 0, z = 0;
    bool operator==(const CellKey& o) const { return x == o.x && y == o.y && z == o.z; }
};

struct CellKeyHash {
    size_t operator()(const CellKey& k) const {
        size_t h = static_cast<size_t>(k.x) * 73856093u;
        h ^= static_cast<size_t>(k.y) * 19349663u;
        h ^= static_cast<size_t>(k.z) * 83492791u;
        return h;
    }
};

struct LocalSample {
    float sdf = 1.f;
    bool observed = false;
};

// One block's 9^3 corner cache (cells whose min corner lies in the block may
// reach one voxel into each neighbouring block).
constexpr int kCacheDim = TsdfVolume::kBlockSize + 1;

inline LocalSample fetch(const TsdfVolume& volume, int vx, int vy, int vz) {
    LocalSample out;
    const TsdfVolume::Block* block = volume.blockAt(vx >> 3, vy >> 3, vz >> 3);
    if (block == nullptr) return out;
    const TsdfVolume::Voxel& v =
        block->voxels[((vz & 7) * TsdfVolume::kBlockSize + (vy & 7)) * TsdfVolume::kBlockSize +
                      (vx & 7)];
    if (v.weight > 0.f) {
        out.sdf = v.sdf;
        out.observed = true;
    }
    return out;
}

// Produces the 8 corner values of a cell. Unobserved corners (outside the fused
// truncation band, e.g. deep inside a wall or outside the scanned area) inherit
// the value of their nearest observed neighbour instead of defaulting to "free
// space". Without this, the far boundary of the band would generate a second,
// inverted shell (a well-known artifact of band-restricted TSDF fusion).
// Returns false when no corner was observed at all.
bool cellSdfValues(const LocalSample corners[8], float out[8]) {
    int observedMask = 0;
    for (int c = 0; c < 8; ++c) {
        if (corners[c].observed) observedMask |= (1 << c);
    }
    if (observedMask == 0) return false;

    for (int c = 0; c < 8; ++c) {
        if (corners[c].observed) {
            out[c] = corners[c].sdf;
            continue;
        }
        // Copy from an adjacent observed corner (Manhattan distance <= 1) only.
        // Propagating band values further would let a single observation spread
        // arbitrarily deep into unobserved space and create phantom surfaces
        // ("flaps") far away from anything a camera actually saw.
        const int x = c & 1, y = (c >> 1) & 1, z = (c >> 2) & 1;
        int best = -1;
        int bestDist = 99;
        for (int o = 0; o < 8; ++o) {
            if (!corners[o].observed) continue;
            const int dist = std::abs((o & 1) - x) + std::abs(((o >> 1) & 1) - y) +
                             std::abs(((o >> 2) & 1) - z);
            if (dist < bestDist) {
                bestDist = dist;
                best = o;
            }
        }
        if (best < 0 || bestDist > 1) return false;  // cell not resolvable
        out[c] = corners[best].sdf;
    }
    return true;
}

}  // namespace

size_t extractSurfaceNets(const TsdfVolume& volume, Mesh& out) {
    out.clear();
    const TsdfConfig& config = volume.config();
    const float voxelSize = config.voxelSize;
    const int dim = config.gridDim;
    const int cellDim = dim - 1;
    if (cellDim < 2) return 0;

    const Vec3 gridOrigin = config.origin;
    const int blocksPerAxis = (dim + TsdfVolume::kBlockSize - 1) / TsdfVolume::kBlockSize;

    // Cell (in voxel units) -> mesh vertex index.
    std::unordered_map<CellKey, uint32_t, CellKeyHash> cellVertices;
    cellVertices.reserve(1u << 14);
    int emittedQuads = 0;
    int duplicateQuads = 0;

    // Lazily creates the vertex for a cell; returns UINT32_MAX when the cell is
    // entirely inside or entirely outside the surface (or out of range).
    const auto vertexForCell = [&](int cx, int cy, int cz) -> uint32_t {
        if (cx < 0 || cy < 0 || cz < 0 || cx >= cellDim || cy >= cellDim || cz >= cellDim) {
            return UINT32_MAX;
        }
        const CellKey key{cx, cy, cz};
        const auto it = cellVertices.find(key);
        if (it != cellVertices.end()) return it->second;

        LocalSample samples[8];
        for (int c = 0; c < 8; ++c) {
            samples[c] = fetch(volume, cx + (c & 1), cy + ((c >> 1) & 1), cz + ((c >> 2) & 1));
        }
        float corners[8];
        if (!cellSdfValues(samples, corners)) return UINT32_MAX;

        uint8_t mask = 0;
        for (int c = 0; c < 8; ++c) {
            if (corners[c] < 0.f) mask |= static_cast<uint8_t>(1u << c);
        }
        if (mask == 0u || mask == 0xFFu) return UINT32_MAX;

        // Dual vertex = average of edge/iso intersections inside the cell.
        Vec3 local(0.f);
        int crossings = 0;
        for (const auto& edge : kEdgeCorners) {
            const int c0 = edge[0];
            const int c1 = edge[1];
            const float a = corners[c0];
            const float b = corners[c1];
            if ((a < 0.f) == (b < 0.f)) continue;
            const float denom = a - b;
            const float t = std::abs(denom) > 1e-9f ? clampf(a / denom, 0.f, 1.f) : 0.5f;
            const Vec3 pa(static_cast<float>(c0 & 1), static_cast<float>((c0 >> 1) & 1),
                          static_cast<float>((c0 >> 2) & 1));
            const Vec3 pb(static_cast<float>(c1 & 1), static_cast<float>((c1 >> 1) & 1),
                          static_cast<float>((c1 >> 2) & 1));
            local += lerp(pa, pb, t);
            ++crossings;
        }
        if (crossings == 0) return UINT32_MAX;
        local = local / static_cast<float>(crossings);

        // Gradient of the trilinear field at the cell centre (exact for trilinear
        // interpolation, no extra memory fetches).
        const Vec3 grad(
            ((corners[1] - corners[0]) + (corners[3] - corners[2]) + (corners[5] - corners[4]) +
             (corners[7] - corners[6])) *
                0.25f / voxelSize,
            ((corners[2] - corners[0]) + (corners[3] - corners[1]) + (corners[6] - corners[4]) +
             (corners[7] - corners[5])) *
                0.25f / voxelSize,
            ((corners[4] - corners[0]) + (corners[5] - corners[1]) + (corners[6] - corners[2]) +
             (corners[7] - corners[3])) *
                0.25f / voxelSize);

        Vec3 normal = grad.normalized();
        if (normal.lengthSquared() < 0.5f) {
            // Fall back to the direction towards free space.
            normal = Vec3(0.f, 1.f, 0.f);
            for (int c = 0; c < 8; ++c) {
                if (corners[c] > 0.f) {
                    normal = Vec3(static_cast<float>(c & 1) - 0.5f,
                                  static_cast<float>((c >> 1) & 1) - 0.5f,
                                  static_cast<float>((c >> 2) & 1) - 0.5f)
                                 .normalized();
                    break;
                }
            }
        }

        const uint32_t index = static_cast<uint32_t>(out.positions.size());
        out.positions.push_back(
            gridOrigin + Vec3((static_cast<float>(cx) + local.x) * voxelSize,
                              (static_cast<float>(cy) + local.y) * voxelSize,
                              (static_cast<float>(cz) + local.z) * voxelSize));
        out.normals.push_back(normal);
        out.colors.push_back(Vec3(0.82f, 0.86f, 0.9f));
        cellVertices.emplace(key, index);
        return index;
    };

    // Every grid edge is shared by four cells, so each quad would otherwise be
    // emitted up to four times. De-duplicate on the exact vertex id set.
    std::unordered_set<uint64_t> emitted;
    emitted.reserve(1u << 15);
    const auto emitQuad = [&](int cx, int cy, int cz, const int offsets[4][3]) {
        uint32_t v[4];
        for (int q = 0; q < 4; ++q) {
            v[q] = vertexForCell(cx + offsets[q][0], cy + offsets[q][1], cz + offsets[q][2]);
            if (v[q] == UINT32_MAX) return;
        }
        if (v[0] == v[1] || v[1] == v[2] || v[2] == v[3] || v[3] == v[0]) {
            ++duplicateQuads;
            return;
        }
        if (v[0] == v[2] || v[1] == v[3]) return;  // folded quad
        uint32_t sorted[4] = {v[0], v[1], v[2], v[3]};
        std::sort(sorted, sorted + 4);
        const uint64_t key = (static_cast<uint64_t>(sorted[0]) << 48) |
                             (static_cast<uint64_t>(sorted[1]) << 32) |
                             (static_cast<uint64_t>(sorted[2]) << 16) | sorted[3];
        if (!emitted.insert(key).second) return;
        ++emittedQuads;
        out.indices.push_back(v[0]);
        out.indices.push_back(v[1]);
        out.indices.push_back(v[2]);
        out.indices.push_back(v[0]);
        out.indices.push_back(v[2]);
        out.indices.push_back(v[3]);
    };

    // Iterate cells whose min corner lies inside allocated blocks only.
    std::vector<LocalSample> cache(static_cast<size_t>(kCacheDim) * kCacheDim * kCacheDim);
    for (int bz = 0; bz < blocksPerAxis; ++bz) {
        for (int by = 0; by < blocksPerAxis; ++by) {
            for (int bx = 0; bx < blocksPerAxis; ++bx) {
                if (volume.blockAt(bx, by, bz) == nullptr) continue;

                const int baseX = bx * TsdfVolume::kBlockSize;
                const int baseY = by * TsdfVolume::kBlockSize;
                const int baseZ = bz * TsdfVolume::kBlockSize;

                for (int k = 0; k < kCacheDim; ++k) {
                    for (int j = 0; j < kCacheDim; ++j) {
                        for (int i = 0; i < kCacheDim; ++i) {
                            cache[(k * kCacheDim + j) * kCacheDim + i] =
                                fetch(volume, baseX + i, baseY + j, baseZ + k);
                        }
                    }
                }
                const auto sampleLocal = [&](int i, int j, int k) -> const LocalSample& {
                    return cache[(k * kCacheDim + j) * kCacheDim + i];
                };

                for (int lz = 0; lz < TsdfVolume::kBlockSize; ++lz) {
                    for (int ly = 0; ly < TsdfVolume::kBlockSize; ++ly) {
                        for (int lx = 0; lx < TsdfVolume::kBlockSize; ++lx) {
                            LocalSample samples[8];
                            for (int c = 0; c < 8; ++c) {
                                samples[c] = sampleLocal(lx + (c & 1), ly + ((c >> 1) & 1),
                                                         lz + ((c >> 2) & 1));
                            }
                            float corners[8];
                            if (!cellSdfValues(samples, corners)) continue;

                            const int cx = baseX + lx;
                            const int cy = baseY + ly;
                            const int cz = baseZ + lz;

                            for (int e = 0; e < 12; ++e) {
                                const float a = corners[kEdgeCorners[e][0]];
                                const float b = corners[kEdgeCorners[e][1]];
                                if ((a < 0.f) == (b < 0.f)) continue;
                                emitQuad(cx, cy, cz, kEdgeCells[e]);
                            }
                        }
                    }
                }
            }
        }
    }

    // Orientation: SDF increases towards free space, so vertex normals point
    // outwards. Flip triangles whose geometric normal disagrees.
    for (size_t t = 0; t + 2 < out.indices.size(); t += 3) {
        uint32_t i0 = out.indices[t], i1 = out.indices[t + 1], i2 = out.indices[t + 2];
        const Vec3& a = out.positions[i0];
        const Vec3& b = out.positions[i1];
        const Vec3& c = out.positions[i2];
        const Vec3 geo = cross(b - a, c - a);
        const Vec3 avgNormal = out.normals[i0] + out.normals[i1] + out.normals[i2];
        if (dot(geo, avgNormal) < 0.f) {
            std::swap(out.indices[t + 1], out.indices[t + 2]);
        }
    }

    out.removeDegenerateTriangles();
    out.removeUnreferencedVertices();
    MSCAN_LOG_DEBUG("SurfaceNets", "emitted %d quads, skipped %d degenerate", emittedQuads,
                    duplicateQuads);
    return out.triangleCount();
}

}  // namespace mscan
