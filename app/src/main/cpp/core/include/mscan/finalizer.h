#pragma once
// Post-scan finalisation: turns a live TSDF volume into a share-ready asset.
//
// Steps (each reports progress to the UI):
//   1. fuse remaining depth -> extract full-resolution mesh
//   2. remove flyers, fill holes, Laplacian smoothing
//   3. QEM decimation to a target triangle budget
//   4. UV atlas unwrap
//   5. texture baking from keyframes
//   6. export to the requested formats

#include <atomic>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

#include "mscan/export_manager.h"
#include "mscan/keyframe.h"
#include "mscan/mesh.h"
#include "mscan/point_cloud.h"
#include "mscan/texture.h"

namespace mscan {

enum class FinalizeStage : int {
    kIdle = 0,
    kMeshExtraction = 1,
    kCleanup = 2,
    kDecimation = 3,
    kUnwrap = 4,
    kTexturing = 5,
    kExport = 6,
    kDone = 7,
    kFailed = 8,
};

struct FinalizeOptions {
    Texture texture;
    size_t targetTriangles = 300000;
    float decimationRatio = 0.f;    // 0 => derive from targetTriangles
    int atlasSize = 2048;
    bool fillHoles = true;
    bool smooth = true;
    int smoothIterations = 3;
    bool bakeTexture = true;
    std::vector<Keyframe> keyframes;
    int maxConcurrentKeyframes = 6;  // RAM guard: only N keyframes loaded at once
    ExportRequest exportRequest;
};

struct FinalizeProgress {
    FinalizeStage stage = FinalizeStage::kIdle;
    float fraction = 0.f;       // 0..1 within the whole job
    const char* message = "";
    size_t triangles = 0;
    float secondsRemaining = -1.f;
};

struct FinalizeResult {
    bool success = false;
    Mesh mesh;
    Texture texture;
    PointCloud previewCloud;
    ExportResult exportResult;
    float seconds = 0.f;
    std::string error;
};

using ProgressCallback = std::function<void(const FinalizeProgress&)>;

class Finalizer {
public:
    // Synchronous; call from a background thread / coroutine dispatcher.
    FinalizeResult run(Mesh&& rawMesh, const PointCloud* cloud, FinalizeOptions options,
                       const ProgressCallback& progress,
                       const std::atomic<bool>* cancelFlag = nullptr);
};

// Loads keyframes from disk in RAM-bounded batches for the baker.
std::vector<Keyframe> loadKeyframesBatched(const std::string& keyframeDirectory,
                                           const std::vector<uint32_t>& ids, int maxLoaded);

}  // namespace mscan
