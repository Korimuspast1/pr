#include "mscan/finalizer.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <filesystem>

#include "mscan/keyframe_store.h"
#include "mscan/log.h"
#include "mscan/mesh_ops.h"
#include "mscan/texture_baker.h"
#include "mscan/uv_atlas.h"

namespace mscan {
namespace {

constexpr const char* kTag = "Finalizer";

double nowSeconds() {
    using namespace std::chrono;
    return duration<double>(steady_clock::now().time_since_epoch()).count();
}

}  // namespace

std::vector<Keyframe> loadKeyframesBatched(const std::string& keyframeDirectory,
                                           const std::vector<uint32_t>& ids, int maxLoaded) {
    std::vector<Keyframe> out;
    KeyframeStore store(keyframeDirectory);
    maxLoaded = std::max(1, maxLoaded);
    for (uint32_t id : ids) {
        if (static_cast<int>(out.size()) >= maxLoaded) break;
        Keyframe kf;
        if (!store.read(id, kf)) continue;
        // Downscale the keyframe to at most 1600px to bound RAM/CPU.
        const int limit = 1600;
        if (kf.width > limit || kf.height > limit) {
            const float scale = static_cast<float>(limit) /
                                static_cast<float>(std::max(kf.width, kf.height));
            const int w = std::max(1, static_cast<int>(static_cast<float>(kf.width) * scale));
            const int h = std::max(1, static_cast<int>(static_cast<float>(kf.height) * scale));
            std::vector<uint8_t> dst(static_cast<size_t>(w) * h * 4);
            for (int y = 0; y < h; ++y) {
                const int sy = std::min(kf.height - 1,
                                        static_cast<int>(static_cast<float>(y) / scale));
                for (int x = 0; x < w; ++x) {
                    const int sx = std::min(kf.width - 1,
                                            static_cast<int>(static_cast<float>(x) / scale));
                    const uint8_t* src =
                        kf.rgba.data() + (static_cast<size_t>(sy) * kf.width + sx) * 4;
                    uint8_t* d = dst.data() + (static_cast<size_t>(y) * w + x) * 4;
                    d[0] = src[0];
                    d[1] = src[1];
                    d[2] = src[2];
                    d[3] = src[3];
                }
            }
            kf.rgba.swap(dst);
            kf.width = w;
            kf.height = h;
            kf.intrinsics = kf.intrinsics.scaledTo(static_cast<float>(w) / scale,
                                                   static_cast<float>(h) / scale,
                                                   static_cast<float>(w),
                                                   static_cast<float>(h));
        }
        kf.loaded = true;
        out.push_back(std::move(kf));
    }
    return out;
}

FinalizeResult Finalizer::run(Mesh&& rawMesh, const PointCloud* cloud, FinalizeOptions options,
                              const ProgressCallback& progress,
                              const std::atomic<bool>* cancelFlag) {
    FinalizeResult result;
    const double started = nowSeconds();
    const auto report = [&](FinalizeStage stage, float fraction, const char* message) {
        if (progress) {
            FinalizeProgress p;
            p.stage = stage;
            p.fraction = clampf(fraction, 0.f, 1.f);
            p.message = message;
            p.triangles = result.mesh.triangleCount();
            progress(p);
        }
    };
    const auto cancelled = [&]() { return cancelFlag != nullptr && cancelFlag->load(); };

    report(FinalizeStage::kMeshExtraction, 0.02f, "Extracting surface");
    result.mesh = std::move(rawMesh);
    if (result.mesh.empty()) {
        result.error = "no geometry was reconstructed";
        report(FinalizeStage::kFailed, 1.f, result.error.c_str());
        return result;
    }
    const size_t rawTriangles = result.mesh.triangleCount();

    // ---- Cleanup -----------------------------------------------------------
    report(FinalizeStage::kCleanup, 0.12f, "Removing noise");
    if (cancelled()) {
        result.error = "cancelled";
        report(FinalizeStage::kFailed, 1.f, result.error.c_str());
        return result;
    }
    removeSmallComponents(result.mesh, 32);
    if (options.fillHoles) {
        HoleFillOptions holes;
        holes.maxHoleEdges = 250;
        fillBoundaryHoles(result.mesh, holes);
    }
    if (options.smooth) {
        SmoothOptions smooth;
        smooth.iterations = options.smoothIterations;
        smooth.lambda = 0.35f;
        laplacianSmooth(result.mesh, smooth);
    }
    orientOutwards(result.mesh);

    // ---- Decimation --------------------------------------------------------
    size_t target = options.targetTriangles;
    if (options.decimationRatio > 0.f) {
        target = static_cast<size_t>(static_cast<float>(result.mesh.triangleCount()) *
                                     clampf(options.decimationRatio, 0.02f, 1.f));
    }
    if (target > 0 && result.mesh.triangleCount() > target) {
        report(FinalizeStage::kDecimation, 0.28f, "Optimising mesh");
        DecimateOptions decimate;
        decimate.targetTriangles = target;
        decimate.preserveBoundary = false;  // holes are closed by now
        decimateQuadric(result.mesh, decimate);
        // Pruning non-manifold fins during decimation can open tiny slits;
        // close them again so the shipped asset is watertight.
        HoleFillOptions afterHoles;
        afterHoles.maxHoleEdges = 64;
        afterHoles.smoothFilled = false;
        fillBoundaryHoles(result.mesh, afterHoles);
        orientOutwards(result.mesh);
    }
    result.mesh.computeNormals();

    // ---- UV unwrap ---------------------------------------------------------
    AtlasLayout layout;
    if (options.bakeTexture) {
        report(FinalizeStage::kUnwrap, 0.42f, "Unwrapping UVs");
        AtlasOptions atlas;
        atlas.textureSize = options.atlasSize;
        atlas.padding = 2;
        layout = unwrapTriangleAtlas(result.mesh, atlas);
    }

    // ---- Texture bake ------------------------------------------------------
    if (options.bakeTexture && layout.valid() && !options.keyframes.empty()) {
        report(FinalizeStage::kTexturing, 0.55f, "Baking texture");
        BakeOptions bake;
        bake.maxKeyframesPerTriangle = 4;
        bake.exposureCompensation = true;
        result.texture = options.texture;
        const BakeStats stats =
            bakeTextureAtlas(result.mesh, layout, options.keyframes, result.texture, bake);
        if (stats.coverage < 0.02f) {
            MSCAN_LOG_WARN(kTag, "texture coverage is very low (%.1f%%)",
                           stats.coverage * 100.f);
        }
    } else if (options.texture.valid()) {
        result.texture = options.texture;
    }

    // ---- Export ------------------------------------------------------------
    if (cancelled()) {
        result.error = "cancelled";
        report(FinalizeStage::kFailed, 1.f, result.error.c_str());
        return result;
    }
    report(FinalizeStage::kExport, 0.85f, "Writing files");
    ExportRequest request = options.exportRequest;
    request.texture = result.texture;
    std::filesystem::create_directories(request.outputDirectory);
    result.exportResult = exportModel(result.mesh, cloud, request);
    if (!result.exportResult.success) {
        result.error = result.exportResult.error.empty() ? "export failed"
                                                         : result.exportResult.error;
    }

    result.success = !result.mesh.empty();
    result.seconds = static_cast<float>(nowSeconds() - started);
    MSCAN_LOG_INFO(kTag, "finalised %zu -> %zu triangles in %.1fs (%s)", rawTriangles,
                   result.mesh.triangleCount(), result.seconds,
                   result.success ? "ok" : "failed");
    report(FinalizeStage::kDone, 1.f, "Scan ready");
    return result;
}

}  // namespace mscan
