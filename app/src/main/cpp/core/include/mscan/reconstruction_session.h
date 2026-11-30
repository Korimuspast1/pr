#pragma once
// Thread-agnostic orchestration of one scanning session.
//
// Kotlin owns the camera/ARCore loop and calls into this class:
//   start() -> onDepthFrame()*n -> requestPreviewMesh()*n -> finalize()
//
// The session keeps run-time statistics for the HUD (coverage, volume, drift),
// accumulates the registered live point cloud, and hands everything to the
// Finalizer when the user stops scanning.

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "mscan/keyframe.h"
#include "mscan/keyframe_store.h"
#include "mscan/mesh.h"
#include "mscan/point_cloud.h"
#include "mscan/pose_graph.h"
#include "mscan/tsdf_volume.h"

namespace mscan {

struct SessionConfig {
    TsdfConfig tsdf;
    KeyframePolicy keyframes;
    std::string sessionDirectory;   // raw depth dumps + keyframes
    bool accumulatePointCloud = true;
    float cloudVoxelSize = 0.01f;
    size_t maxCloudPoints = 400000;
    float previewIntervalSeconds = 2.f;
};

struct HudSnapshot {
    float coveragePercent = 0.f;
    float volumeCubicMetres = 0.f;
    uint32_t frameCount = 0;
    uint32_t keyframeCount = 0;
    uint32_t pointCount = 0;
    uint32_t surfaceVoxels = 0;
    float driftDegrees = 0.f;
    float trackingQuality = 0.f;   // 0..1, derived from drift + pose jumps
    float elapsedSeconds = 0.f;
    Vec3 boundsMin{0.f};
    Vec3 boundsMax{0.f};
    bool hasData = false;
    float voxelSizeForUi = 0.03f;
};

class ReconstructionSession {
public:
    explicit ReconstructionSession(SessionConfig config);
    ~ReconstructionSession();

    ReconstructionSession(const ReconstructionSession&) = delete;
    ReconstructionSession& operator=(const ReconstructionSession&) = delete;

    void start(const Pose& initialPose, double timestampSeconds);
    void stop();

    // Feeds a depth map (float metres) at the given tracking pose. The colour
    // frame is optional; when provided it is used for voxel colouring.
    bool addDepthFrame(const float* depth, int width, int height, const Intrinsics& intrinsics,
                       const Pose& pose, double timestampSeconds,
                       const uint8_t* rgba = nullptr, int colorWidth = 0, int colorHeight = 0);

    // Feeds a high-res keyframe (copied + compressed to the session directory).
    bool addKeyframe(const uint8_t* rgba, int width, int height, const Intrinsics& intrinsics,
                     const Pose& pose, double timestampSeconds);

    // Live IMU stream used for radar smoothing / drift indication.
    void addImuSample(const ImuSample& sample, double timestampSeconds);

    // Extracts a decimated preview mesh (safe to call every ~2 s from Kotlin).
    bool buildPreviewMesh(Mesh& out, float voxelStride = 1.f) const;

    // Radar overlay points from the current volume.
    void buildRadarCloud(PointCloud& out, size_t maxPoints = 60000) const;

    // All of these take the session mutex: they read the volume while the
    // capture thread may be integrating into it.
    HudSnapshot hud() const;
    bool isScanning() const { return scanning_; }
    const SessionConfig& config() const { return config_; }
    const PointCloud& accumulatedCloud() const { return cloud_; }
    const KeyframeStore& keyframeStore() const { return *keyframeStore_; }

    // Snapshot of registered keyframe metadata (thread-safe copy).
    std::vector<Keyframe> keyframeMetadata() const;

    // Writes the accumulated cloud to pointcloud.ply (called by the finalizer
    // or directly by the UI "quick share PLY" action).
    bool writeAccumulatedCloud(const std::string& path) const;

    void setOnHudUpdate(void (*callback)(const HudSnapshot&, void* userData), void* userData);
    HudSnapshot lastSnapshot() const;

private:
    void updateTrackingQuality(const Pose& pose, double timestampSeconds);
    void notifyHud();

    SessionConfig config_;
    std::unique_ptr<TsdfVolume> volume_;
    std::unique_ptr<KeyframeStore> keyframeStore_;
    PointCloud cloud_;
    ImuOdometry imu_;
    KeyframePolicy keyframePolicy_;

    mutable std::mutex mutex_;
    std::atomic<bool> scanning_{false};
    uint32_t frameCount_ = 0;
    uint32_t keyframeCounter_ = 1;
    double startTimestamp_ = 0.0;
    double lastTimestamp_ = 0.0;
    Pose lastPose_;
    double lastKeyframeTimestamp_ = 0.0;
    Pose lastKeyframePose_;
    bool hasLastKeyframePose_ = false;
    float trackingQuality_ = 1.f;

    void (*hudCallback_)(const HudSnapshot&, void*) = nullptr;
    void* hudUserData_ = nullptr;
    HudSnapshot lastHud_;
};

}  // namespace mscan
