#include "mscan/reconstruction_session.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <filesystem>

#include "mscan/depth_utils.h"
#include "mscan/log.h"
#include "mscan/texture_baker.h"

namespace mscan {
namespace {

constexpr const char* kTag = "Session";

double nowSeconds() {
    using namespace std::chrono;
    return duration<double>(steady_clock::now().time_since_epoch()).count();
}

}  // namespace

ReconstructionSession::ReconstructionSession(SessionConfig config)
    : config_(std::move(config)), keyframePolicy_(config_.keyframes) {
    if (config_.sessionDirectory.empty()) {
        config_.sessionDirectory = "session";
    }
    std::error_code ec;
    std::filesystem::create_directories(config_.sessionDirectory + "/keyframes", ec);
    volume_ = std::make_unique<TsdfVolume>(config_.tsdf);
    keyframeStore_ = std::make_unique<KeyframeStore>(config_.sessionDirectory + "/keyframes");
    lastHud_.voxelSizeForUi = config_.tsdf.voxelSize;
}

ReconstructionSession::~ReconstructionSession() = default;

void ReconstructionSession::start(const Pose& initialPose, double timestampSeconds) {
    std::lock_guard<std::mutex> lock(mutex_);
    volume_->reset();
    cloud_.clear();
    frameCount_ = 0;
    keyframeCounter_ = 1;
    startTimestamp_ = timestampSeconds > 0.0 ? timestampSeconds : nowSeconds();
    lastTimestamp_ = startTimestamp_;
    lastPose_ = initialPose;
    imu_.reset(initialPose);
    hasLastKeyframePose_ = false;
    trackingQuality_ = 1.f;
    scanning_ = true;
    MSCAN_LOG_INFO(kTag, "session started in %s", config_.sessionDirectory.c_str());
}

void ReconstructionSession::stop() {
    scanning_ = false;
    MSCAN_LOG_INFO(kTag, "session stopped after %u frames, %u keyframes", frameCount_,
                   keyframeCounter_ - 1);
}

bool ReconstructionSession::addDepthFrame(const float* depth, int width, int height,
                                          const Intrinsics& intrinsics, const Pose& pose,
                                          double timestampSeconds, const uint8_t* rgba,
                                          int colorWidth, int colorHeight) {
    if (!scanning_ || depth == nullptr) return false;
    std::lock_guard<std::mutex> lock(mutex_);

    DepthFrame frame;
    frame.depth = depth;
    frame.width = width;
    frame.height = height;
    frame.intrinsics = intrinsics;
    frame.pose = pose;

    ColorFrame color;
    const ColorFrame* colorPtr = nullptr;
    if (rgba != nullptr && colorWidth > 0 && colorHeight > 0) {
        color.rgba = rgba;
        color.width = colorWidth;
        color.height = colorHeight;
        // ARCore colour intrinsics typically differ; the caller passes the
        // depth intrinsics scaled to the colour image.
        color.intrinsics = intrinsics.scaledTo(static_cast<float>(width),
                                               static_cast<float>(height),
                                               static_cast<float>(colorWidth),
                                               static_cast<float>(colorHeight));
        colorPtr = &color;
    }

    if (!volume_->integrate(frame, colorPtr)) return false;

    if (config_.accumulatePointCloud) {
        PointCloud sparse;
        depthToPointCloud(frame, sparse, 6, colorPtr != nullptr, colorPtr);
        cloud_.append(sparse);
        if (cloud_.size() > config_.maxCloudPoints) {
            cloud_.voxelDownsample(config_.cloudVoxelSize);
            if (cloud_.size() > config_.maxCloudPoints) {
                cloud_.randomDownsample(config_.maxCloudPoints);
            }
        }
    }

    ++frameCount_;
    lastPose_ = pose;
    lastTimestamp_ = timestampSeconds;
    updateTrackingQuality(pose, timestampSeconds);

    HudSnapshot snapshot = hud();
    lastHud_ = snapshot;
    if (hudCallback_ != nullptr) hudCallback_(snapshot, hudUserData_);
    return true;
}

void ReconstructionSession::updateTrackingQuality(const Pose& pose, double timestampSeconds) {
    const float dt = static_cast<float>(std::max(1e-3, timestampSeconds - lastTimestamp_ + 1e-3));
    const float speed = (pose.translation - lastPose_.translation).length() / dt;
    // Human scanners move ~0.1–0.6 m/s. Fast motion + IMU disagreement degrade
    // the score, which drives the "move slower" HUD hint.
    float quality = 1.f;
    if (speed > 1.2f) quality -= clampf((speed - 1.2f) / 2.f, 0.f, 0.5f);
    quality -= clampf(imu_.driftDegrees() / 30.f, 0.f, 0.5f);
    trackingQuality_ = trackingQuality_ * 0.8f + quality * 0.2f;
}

void ReconstructionSession::addImuSample(const ImuSample& sample, double timestampSeconds) {
    (void)timestampSeconds;
    std::lock_guard<std::mutex> lock(mutex_);
    imu_.addImu(sample);
}

bool ReconstructionSession::addKeyframe(const uint8_t* rgba, int width, int height,
                                        const Intrinsics& intrinsics, const Pose& pose,
                                        double timestampSeconds) {
    if (!scanning_ || rgba == nullptr || width < 8 || height < 8) return false;
    std::lock_guard<std::mutex> lock(mutex_);

    const float secondsSince = static_cast<float>(timestampSeconds - lastKeyframeTimestamp_);
    if (hasLastKeyframePose_) {
        const KeyframeDecision decision = KeyframeStore::shouldCapture(
            keyframePolicy_, lastKeyframePose_, pose, secondsSince);
        if (!decision.capture) return false;
        MSCAN_LOG_DEBUG(kTag, "keyframe triggered by %s", decision.reason);
    }

    Keyframe kf;
    kf.id = keyframeCounter_++;
    kf.width = width;
    kf.height = height;
    kf.intrinsics = intrinsics;
    kf.pose = pose;
    kf.timestampSeconds = timestampSeconds;
    kf.rgba.assign(rgba, rgba + static_cast<size_t>(width) * height * 4u);
    kf.exposure = 1.f;

    if (!keyframeStore_->write(kf)) return false;

    lastKeyframeTimestamp_ = timestampSeconds;
    lastKeyframePose_ = pose;
    hasLastKeyframePose_ = true;
    return true;
}

bool ReconstructionSession::buildPreviewMesh(Mesh& out, float voxelStride) const {
    if (voxelStride < 1.f) voxelStride = 1.f;
    volume_->extractMesh(out);
    if (out.empty()) return false;
    if (voxelStride > 1.01f) {
        out.weldVertices(config_.tsdf.voxelSize * voxelStride * 0.5f);
    }
    return true;
}

void ReconstructionSession::buildRadarCloud(PointCloud& out, size_t maxPoints) const {
    volume_->extractPointCloud(out, maxPoints);
}

HudSnapshot ReconstructionSession::hud() const {
    HudSnapshot snapshot;
    const TsdfStats stats = volume_->stats();
    snapshot.frameCount = frameCount_;
    snapshot.keyframeCount = static_cast<uint32_t>(keyframeStore_->count());
    snapshot.pointCount = static_cast<uint32_t>(cloud_.size());
    snapshot.surfaceVoxels = stats.surfaceVoxels;
    snapshot.hasData = stats.hasData;
    snapshot.boundsMin = stats.boundsMin;
    snapshot.boundsMax = stats.boundsMax;
    snapshot.driftDegrees = imu_.driftDegrees();
    snapshot.trackingQuality = trackingQuality_;
    snapshot.elapsedSeconds = static_cast<float>(lastTimestamp_ - startTimestamp_);

    if (stats.hasData) {
        snapshot.volumeCubicMetres = (stats.boundsMax.x - stats.boundsMin.x) *
                                     (stats.boundsMax.y - stats.boundsMin.y) *
                                     (stats.boundsMax.z - stats.boundsMin.z);
    }
    // Coverage: fraction of the bounding volume that received surface samples,
    // normalised against a typical room-scale ceiling (≈ 15k surface voxels).
    snapshot.coveragePercent =
        clampf(static_cast<float>(stats.surfaceVoxels) / 15000.f, 0.f, 1.f) * 100.f;
    return snapshot;
}

std::vector<Keyframe> ReconstructionSession::keyframeMetadata() const {
    std::vector<Keyframe> out;
    std::lock_guard<std::mutex> lock(mutex_);
    for (uint32_t id : keyframeStore_->ids()) {
        Keyframe kf;
        if (keyframeStore_->readMetadata(id, kf)) out.push_back(std::move(kf));
    }
    return out;
}

bool ReconstructionSession::writeAccumulatedCloud(const std::string& path) const {
    std::lock_guard<std::mutex> lock(mutex_);
    if (cloud_.empty()) return false;
    return cloud_.writePly(path);
}

void ReconstructionSession::setOnHudUpdate(void (*callback)(const HudSnapshot&, void* userData),
                                           void* userData) {
    hudCallback_ = callback;
    hudUserData_ = userData;
}

HudSnapshot ReconstructionSession::lastSnapshot() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return lastHud_;
}

}  // namespace mscan
