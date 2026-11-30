#pragma once
// Truncated Signed Distance Function volume with lazy 8x8x8 voxel block
// allocation (voxel hashing). This is the heart of the live reconstruction:
// every depth frame is fused into the volume, surfaces are extracted on demand.

#include <cstdint>
#include <memory>
#include <unordered_map>
#include <vector>

#include "mscan/math3d.h"
#include "mscan/mesh.h"
#include "mscan/point_cloud.h"

namespace mscan {

struct Intrinsics {
    float fx = 0.f;
    float fy = 0.f;
    float cx = 0.f;
    float cy = 0.f;

    bool valid() const { return fx > 1.f && fy > 1.f; }

    // Re-scales intrinsics captured at (srcW, srcH) to (dstW, dstH).
    Intrinsics scaledTo(float srcW, float srcH, float dstW, float dstH) const {
        const float sx = dstW / srcW;
        const float sy = dstH / srcH;
        Intrinsics out;
        out.fx = fx * sx;
        out.fy = fy * sy;
        out.cx = cx * sx;
        out.cy = cy * sy;
        return out;
    }
};

struct DepthFrame {
    const float* depth = nullptr;  // metres, width*height, row-major
    int width = 0;
    int height = 0;
    Intrinsics intrinsics;
    Pose pose;  // camera-to-world
};

struct ColorFrame {
    const uint8_t* rgba = nullptr;  // RGBA8, width*height*4
    int width = 0;
    int height = 0;
    Intrinsics intrinsics;
};

struct TsdfConfig {
    float voxelSize = 0.03f;        // metres per voxel
    int gridDim = 160;              // voxels per axis (cube, centred on origin)
    Vec3 origin{-2.4f, -1.5f, -2.4f};
    float truncationVoxels = 4.f;   // truncation distance = truncationVoxels * voxelSize
    float maxWeight = 256.f;
    float minDepth = 0.15f;
    float maxDepth = 4.5f;
    bool bilateralFilter = true;
    bool integrateColor = true;

    // Hard ceiling on allocated blocks (~3 KB each). 16384 blocks ≈ 48 MB;
    // beyond this a frame is dropped instead of growing until the OOM killer
    // takes the process. Scans are bounded to a room, not a city block.
    size_t maxBlocks = 16384;
};

struct TsdfStats {
    uint32_t allocatedBlocks = 0;
    uint32_t observedVoxels = 0;    // voxels that received at least one update
    uint32_t surfaceVoxels = 0;     // voxels close to the iso-surface
    Vec3 boundsMin{0.f};
    Vec3 boundsMax{0.f};
    bool hasData = false;
    float voxelSize = 0.f;
    uint32_t framesIntegrated = 0;
    uint32_t droppedBlocks = 0;   // frames that hit the maxBlocks ceiling
};

class TsdfVolume {
public:
    static constexpr int kBlockSize = 8;
    static constexpr uint32_t kBlockVoxels = kBlockSize * kBlockSize * kBlockSize;

    struct Voxel {
        float sdf = 1.f;        // metres, positive in observed free space
        float weight = 0.f;
        uint32_t color = 0xFFFFFFFFu;  // r | g<<8 | b<<16 | a<<24, sRGB
    };

    struct Block {
        Voxel voxels[kBlockVoxels];
    };

    explicit TsdfVolume(TsdfConfig config = {});

    void reset();
    const TsdfConfig& config() const { return config_; }

    // Fuses one depth frame. Returns false when the frame is invalid.
    bool integrate(const DepthFrame& depth, const ColorFrame* color = nullptr);

    // Samples the ISO surface using a dual surface-nets extractor (the mobile
    // friendly member of the marching-cubes family). Vertex normals come from
    // the SDF gradient and are always filled.
    bool extractMesh(Mesh& out) const;

    // Extracts points that sit on the zero-crossing, for the radar overlay.
    void extractPointCloud(PointCloud& out, size_t maxPoints = 120000,
                           float minWeight = 1.5f) const;

    TsdfStats stats() const;

    // Accessors used by tests and exporters.
    const Block* blockAt(int bx, int by, int bz) const { return getBlock(bx, by, bz); }
    bool sampleSdf(const Vec3& world, float& sdfOut) const;
    Vec3 voxelToWorld(int vx, int vy, int vz) const;

private:
    static uint32_t blockKey(int bx, int by, int bz) {
        return (static_cast<uint32_t>(bx) & 0x3FFu) |
               ((static_cast<uint32_t>(by) & 0x3FFu) << 10) |
               ((static_cast<uint32_t>(bz) & 0x3FFu) << 20);
    }

    Block* getBlock(int bx, int by, int bz) const;
    Block* ensureBlock(int bx, int by, int bz);
    const Voxel* voxelAt(int vx, int vy, int vz) const;
    Vec3 gradientAt(int vx, int vy, int vz) const;

    TsdfConfig config_;
    int blocksPerAxis_ = 0;
    float truncation_ = 0.f;

    mutable std::unordered_map<uint32_t, std::unique_ptr<Block>> blocks_;
    TsdfStats stats_;
    std::vector<uint32_t> activeBlocks_;  // reusable frame scratch list

    // Running count of voxels inside the iso-surface band with weight >= 1.
    // Maintained during integrate(): recomputing it by walking every block on
    // every HUD read meant ~8M voxel visits per frame at full occupancy, all of
    // it while holding the session mutex.
    uint32_t surfaceVoxels_ = 0;
    float surfaceBand_ = 0.f;
};

}  // namespace mscan
