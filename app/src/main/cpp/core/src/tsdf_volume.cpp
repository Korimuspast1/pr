#include "mscan/tsdf_volume.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "mscan/depth_utils.h"
#include "mscan/surface_nets.h"
#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "Tsdf";

inline uint32_t packColor(uint8_t r, uint8_t g, uint8_t b) {
    return static_cast<uint32_t>(r) | (static_cast<uint32_t>(g) << 8) |
           (static_cast<uint32_t>(b) << 16) | 0xFF000000u;
}

inline void unpackColor(uint32_t c, uint8_t* rgb) {
    rgb[0] = static_cast<uint8_t>(c & 0xFF);
    rgb[1] = static_cast<uint8_t>((c >> 8) & 0xFF);
    rgb[2] = static_cast<uint8_t>((c >> 16) & 0xFF);
}

// Bilinear depth lookup; returns false when any tap is invalid.
inline bool sampleDepthBilinear(const float* depth, int w, int h, float u, float v,
                                float& out) {
    if (u < 0.f || v < 0.f || u > static_cast<float>(w - 1) || v > static_cast<float>(h - 1)) {
        return false;
    }
    const int x0 = static_cast<int>(u);
    const int y0 = static_cast<int>(v);
    const int x1 = std::min(x0 + 1, w - 1);
    const int y1 = std::min(y0 + 1, h - 1);
    const float tx = u - static_cast<float>(x0);
    const float ty = v - static_cast<float>(y0);
    const float d00 = depth[y0 * w + x0];
    const float d10 = depth[y0 * w + x1];
    const float d01 = depth[y1 * w + x0];
    const float d11 = depth[y1 * w + x1];
    // A zero tap means "invalid" in ARCore raw depth; skip such pixels.
    if (d00 <= 0.f || d10 <= 0.f || d01 <= 0.f || d11 <= 0.f) return false;
    out = (d00 * (1.f - tx) + d10 * tx) * (1.f - ty) + (d01 * (1.f - tx) + d11 * tx) * ty;
    return out > 0.f;
}

}  // namespace

TsdfVolume::TsdfVolume(TsdfConfig config) : config_(config) {
    config_.gridDim = std::max(16, config_.gridDim);
    blocksPerAxis_ = (config_.gridDim + kBlockSize - 1) / kBlockSize;
    truncation_ = config_.truncationVoxels * config_.voxelSize;
    stats_.voxelSize = config_.voxelSize;
    surfaceBand_ = config_.voxelSize * 1.5f;
    blocks_.reserve(static_cast<size_t>(blocksPerAxis_) * blocksPerAxis_);
}

void TsdfVolume::reset() {
    blocks_.clear();
    stats_ = TsdfStats{};
    stats_.voxelSize = config_.voxelSize;
    activeBlocks_.clear();
    surfaceVoxels_ = 0;
    surfaceBand_ = config_.voxelSize * 1.5f;
    blocks_.reserve(static_cast<size_t>(blocksPerAxis_) * blocksPerAxis_);
}

TsdfVolume::Block* TsdfVolume::getBlock(int bx, int by, int bz) const {
    const auto it = blocks_.find(blockKey(bx, by, bz));
    return it == blocks_.end() ? nullptr : it->second.get();
}

TsdfVolume::Block* TsdfVolume::ensureBlock(int bx, int by, int bz) {
    const uint32_t key = blockKey(bx, by, bz);
    const auto it = blocks_.find(key);
    if (it != blocks_.end()) return it->second.get();

    // Budget guard: never grow past the configured ceiling. Dropping a block
    // costs a little coverage; blowing the heap costs the whole session.
    if (blocks_.size() >= config_.maxBlocks) {
        ++stats_.droppedBlocks;
        return nullptr;
    }

    auto block = std::make_unique<Block>();
    Block* raw = block.get();
    blocks_.emplace(key, std::move(block));

    // Grow the world bounds lazily so the HUD can show the scan volume.
    const Vec3 bmin = voxelToWorld(bx * kBlockSize, by * kBlockSize, bz * kBlockSize);
    const Vec3 bmax = voxelToWorld(bx * kBlockSize + kBlockSize, by * kBlockSize + kBlockSize,
                                   bz * kBlockSize + kBlockSize);
    if (!stats_.hasData) {
        stats_.boundsMin = bmin;
        stats_.boundsMax = bmax;
        stats_.hasData = true;
    } else {
        stats_.boundsMin = vmin(stats_.boundsMin, bmin);
        stats_.boundsMax = vmax(stats_.boundsMax, bmax);
    }
    stats_.allocatedBlocks = static_cast<uint32_t>(blocks_.size());
    return raw;
}

Vec3 TsdfVolume::voxelToWorld(int vx, int vy, int vz) const {
    return config_.origin +
           Vec3((static_cast<float>(vx) + 0.5f) * config_.voxelSize,
                (static_cast<float>(vy) + 0.5f) * config_.voxelSize,
                (static_cast<float>(vz) + 0.5f) * config_.voxelSize);
}

const TsdfVolume::Voxel* TsdfVolume::voxelAt(int vx, int vy, int vz) const {
    if (vx < 0 || vy < 0 || vz < 0) return nullptr;
    const int bx = vx >> 3, by = vy >> 3, bz = vz >> 3;
    const Block* block = getBlock(bx, by, bz);
    if (block == nullptr) return nullptr;
    const int lx = vx & 7, ly = vy & 7, lz = vz & 7;
    return &block->voxels[(lz * kBlockSize + ly) * kBlockSize + lx];
}

Vec3 TsdfVolume::gradientAt(int vx, int vy, int vz) const {
    const Voxel* x0 = voxelAt(vx - 1, vy, vz);
    const Voxel* x1 = voxelAt(vx + 1, vy, vz);
    const Voxel* y0 = voxelAt(vx, vy - 1, vz);
    const Voxel* y1 = voxelAt(vx, vy + 1, vz);
    const Voxel* z0 = voxelAt(vx, vy, vz - 1);
    const Voxel* z1 = voxelAt(vx, vy, vz + 1);
    const float inv = 0.5f / config_.voxelSize;
    const auto s = [](const Voxel* v) { return v == nullptr ? 1.f : v->sdf; };
    return Vec3((s(x1) - s(x0)) * inv, (s(y1) - s(y0)) * inv, (s(z1) - s(z0)) * inv);
}

bool TsdfVolume::integrate(const DepthFrame& frame, const ColorFrame* color) {
    if (frame.depth == nullptr || frame.width < 8 || frame.height < 8 ||
        !frame.intrinsics.valid()) {
        return false;
    }

    std::vector<float> filtered;
    const float* depth = frame.depth;
    if (config_.bilateralFilter) {
        filtered.resize(static_cast<size_t>(frame.width) * frame.height);
        bilateralFilterDepth(frame.depth, frame.width, frame.height, filtered.data(), 2, 2.5f,
                             0.06f);
        depth = filtered.data();
    }

    const Intrinsics& k = frame.intrinsics;
    const float invFx = 1.f / k.fx;
    const float invFy = 1.f / k.fy;
    const float fw = static_cast<float>(frame.width);
    const float fh = static_cast<float>(frame.height);

    // Colour sampling uses normalised rays so the colour image may have a
    // different resolution than the depth map.
    const bool useColor = config_.integrateColor && color != nullptr &&
                          color->rgba != nullptr && color->intrinsics.valid();
    const Intrinsics ck = useColor ? color->intrinsics : Intrinsics{};

    // Only blocks whose centres fall inside the view frustum are touched.
    // This keeps per-frame cost proportional to what the camera can see.
    const float blockRadius = 0.5f * static_cast<float>(kBlockSize) * std::sqrt(3.f) *
                              config_.voxelSize;
    const float minZ = config_.minDepth - blockRadius;
    const float maxZ = config_.maxDepth + blockRadius;

    activeBlocks_.clear();

    // Camera pyramid: blocks behind the camera or far outside the frustum are
    // skipped before touching any voxel.
    const float minU = -32.f, maxU = fw + 32.f, minV = -32.f, maxV = fh + 32.f;

    for (int bz = 0; bz < blocksPerAxis_; ++bz) {
        for (int by = 0; by < blocksPerAxis_; ++by) {
            for (int bx = 0; bx < blocksPerAxis_; ++bx) {
                const Vec3 center = voxelToWorld(bx * kBlockSize + kBlockSize / 2,
                                                 by * kBlockSize + kBlockSize / 2,
                                                 bz * kBlockSize + kBlockSize / 2);
                const Vec3 pc = frame.pose.toCamera(center);
                if (pc.z < minZ || pc.z > maxZ || pc.z <= 0.01f) continue;
                {
                    const float u = k.fx * pc.x / pc.z + k.cx;
                    const float v = k.fy * pc.y / pc.z + k.cy;
                    if (u < minU || v < minV || u > maxU || v > maxV) continue;
                }

                // Allocation is lazy: a block is only created once one of its
                // voxels actually receives a measurement. Blocks clipped by the
                // frustum edge used to be allocated with zero fused voxels,
                // which at gridDim 320 meant ~190 MB of empty tiles on the very
                // first frame (and an OOM kill on 4 GB devices).
                Block* block = nullptr;
                bool registered = false;

                for (int lz = 0; lz < kBlockSize; ++lz) {
                    for (int ly = 0; ly < kBlockSize; ++ly) {
                        for (int lx = 0; lx < kBlockSize; ++lx) {
                            const int vx = bx * kBlockSize + lx;
                            const int vy = by * kBlockSize + ly;
                            const int vz = bz * kBlockSize + lz;
                            const Vec3 world = voxelToWorld(vx, vy, vz);
                            const Vec3 cam = frame.pose.toCamera(world);
                            if (cam.z <= config_.minDepth || cam.z >= config_.maxDepth) continue;

                            const float px = k.fx * cam.x / cam.z + k.cx;
                            const float py = k.fy * cam.y / cam.z + k.cy;
                            // Bounds check before the (branch-heavy) bilinear
                            // sampling: the frustum test above is only an
                            // approximation, so most voxels land here.
                            if (px < 0.f || py < 0.f || px > fw - 1.f || py > fh - 1.f) continue;
                            float measured = 0.f;
                            if (!sampleDepthBilinear(depth, frame.width, frame.height, px, py,
                                                     measured)) {
                                continue;
                            }
                            const float sdf = measured - cam.z;
                            // Only fuse the narrow band around the zero crossing.
                            // Free space farther than the truncation and volume
                            // behind the surface carry no surface information and
                            // fusing them would erode the observed geometry from
                            // other viewpoints (classic "carve bleeding").
                            if (sdf < -truncation_ || sdf > truncation_) continue;

                            if (block == nullptr) {
                                if (!registered) {
                                    activeBlocks_.push_back(blockKey(bx, by, bz));
                                    registered = true;
                                }
                                block = ensureBlock(bx, by, bz);
                                if (block == nullptr) break;
                            }

                            Voxel& voxel = block->voxels[(lz * kBlockSize + ly) * kBlockSize + lx];
                            const float clamped = std::min(sdf, truncation_);
                            const float newWeight = std::min(1.f, config_.maxWeight - voxel.weight);
                            if (newWeight <= 0.f) continue;

                            const bool firstTouch = voxel.weight <= 0.f;
                            const float wOld = voxel.weight;
                            const float wNew = wOld + newWeight;
                            voxel.sdf = (voxel.sdf * wOld + clamped * newWeight) / wNew;

                            if (useColor) {
                                // Normalised ray from depth pixel -> colour pixel.
                                const float nx = (px - k.cx) * invFx;
                                const float ny = (py - k.cy) * invFy;
                                const float cu = ck.fx * nx + ck.cx;
                                const float cv = ck.fy * ny + ck.cy;
                                const int ix = static_cast<int>(cu);
                                const int iy = static_cast<int>(cv);
                                if (ix >= 0 && iy >= 0 && ix < color->width && iy < color->height) {
                                    const uint8_t* src = color->rgba +
                                                         (static_cast<size_t>(iy) * color->width + ix) * 4;
                                    uint8_t rgb[3];
                                    unpackColor(voxel.color, rgb);
                                    const float cwgt = newWeight;
                                    const float blend = cwgt / std::max(wNew, 1e-4f);
                                    rgb[0] = static_cast<uint8_t>(rgb[0] + (src[0] - rgb[0]) * blend);
                                    rgb[1] = static_cast<uint8_t>(rgb[1] + (src[1] - rgb[1]) * blend);
                                    rgb[2] = static_cast<uint8_t>(rgb[2] + (src[2] - rgb[2]) * blend);
                                    voxel.color = packColor(rgb[0], rgb[1], rgb[2]);
                                }
                            }
                            const float prevWeight = voxel.weight;
                            const bool wasSurface = prevWeight >= 1.f &&
                                                    std::abs(voxel.sdf) < surfaceBand_;
                            voxel.weight = std::min(wNew, config_.maxWeight);
                            const bool isSurface = voxel.weight >= 1.f &&
                                                   std::abs(voxel.sdf) < surfaceBand_;
                            if (isSurface && !wasSurface) ++surfaceVoxels_;
                            else if (!isSurface && wasSurface && surfaceVoxels_ > 0) --surfaceVoxels_;
                            if (firstTouch) ++stats_.observedVoxels;
                        }
                    }
                }
            }
        }
    }

    ++stats_.framesIntegrated;
    stats_.allocatedBlocks = static_cast<uint32_t>(blocks_.size());
    return true;
}

bool TsdfVolume::extractMesh(Mesh& out) const {
    extractSurfaceNets(*this, out);
    return !out.empty();
}

void TsdfVolume::extractPointCloud(PointCloud& out, size_t maxPoints, float minWeight) const {
    out.clear();
    out.reserve(std::min<size_t>(maxPoints, static_cast<size_t>(stats_.surfaceVoxels) + 16));

    const float band = config_.voxelSize * 0.75f;
    for (const auto& [key, blockPtr] : blocks_) {
        const Block& block = *blockPtr;
        const int bx = static_cast<int>(key & 0x3FFu);
        const int by = static_cast<int>((key >> 10) & 0x3FFu);
        const int bz = static_cast<int>((key >> 20) & 0x3FFu);
        for (int lz = 0; lz < kBlockSize; ++lz) {
            for (int ly = 0; ly < kBlockSize; ++ly) {
                for (int lx = 0; lx < kBlockSize; ++lx) {
                    const Voxel& voxel = block.voxels[(lz * kBlockSize + ly) * kBlockSize + lx];
                    if (voxel.weight < minWeight || std::abs(voxel.sdf) > band) continue;
                    const int vx = bx * kBlockSize + lx;
                    const int vy = by * kBlockSize + ly;
                    const int vz = bz * kBlockSize + lz;
                    const Vec3 grad = gradientAt(vx, vy, vz);
                    const float gradLen2 = grad.lengthSquared();
                    Vec3 p = voxelToWorld(vx, vy, vz);
                    if (gradLen2 > 1e-8f) {
                        p -= grad * (voxel.sdf / gradLen2);
                    }
                    uint8_t rgb[3];
                    unpackColor(voxel.color, rgb);
                    out.push(p, Vec3(rgb[0] / 255.f, rgb[1] / 255.f, rgb[2] / 255.f));
                }
            }
        }
    }
    out.randomDownsample(maxPoints);
}

TsdfStats TsdfVolume::stats() const {
    TsdfStats copy = stats_;
    copy.allocatedBlocks = static_cast<uint32_t>(blocks_.size());

    // O(1): maintained incrementally during integrate(). The previous version
    // walked every voxel of every block here, and this runs on every HUD read
    // (i.e. every frame), inside the session lock.
    copy.surfaceVoxels = surfaceVoxels_;
    return copy;
}

bool TsdfVolume::sampleSdf(const Vec3& world, float& sdfOut) const {
    const Vec3 local = (world - config_.origin) / config_.voxelSize;
    const int vx = static_cast<int>(std::floor(local.x));
    const int vy = static_cast<int>(std::floor(local.y));
    const int vz = static_cast<int>(std::floor(local.z));
    const Vec3 f = local - Vec3(static_cast<float>(vx), static_cast<float>(vy),
                                static_cast<float>(vz));

    // Blocks are allocated lazily, so a sample can straddle an unallocated
    // block. Treat "no block" as pristine free space (sdf = +1, weight 0,
    // voxelWeight() reports 0) instead of failing the lookup: an untouched
    // voxel is exactly what a freshly constructed Voxel holds.
    const Voxel freeVoxel{};
    const auto sample = [&](int x, int y, int z) -> const Voxel* {
        const Voxel* v = voxelAt(x, y, z);
        return v != nullptr ? v : &freeVoxel;
    };
    const Voxel* c000 = sample(vx, vy, vz);
    const Voxel* c100 = sample(vx + 1, vy, vz);
    const Voxel* c010 = sample(vx, vy + 1, vz);
    const Voxel* c110 = sample(vx + 1, vy + 1, vz);
    const Voxel* c001 = sample(vx, vy, vz + 1);
    const Voxel* c101 = sample(vx + 1, vy, vz + 1);
    const Voxel* c011 = sample(vx, vy + 1, vz + 1);
    const Voxel* c111 = sample(vx + 1, vy + 1, vz + 1);
    const auto tri = [&f](float a, float b, float c, float d) {
        const float c00 = a * (1.f - f.x) + b * f.x;
        const float c10 = c * (1.f - f.x) + d * f.x;
        return c00 * (1.f - f.y) + c10 * f.y;
    };
    const float z0 = tri(c000->sdf, c100->sdf, c010->sdf, c110->sdf);
    const float z1 = tri(c001->sdf, c101->sdf, c011->sdf, c111->sdf);
    sdfOut = z0 * (1.f - f.z) + z1 * f.z;
    return true;
}

}  // namespace mscan
