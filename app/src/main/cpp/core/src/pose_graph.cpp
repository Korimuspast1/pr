#include "mscan/pose_graph.h"

#include <algorithm>
#include <cmath>

namespace mscan {

Mat3 orthonormalize(const Mat3& rotation) {
    Vec3 x = rotation.col(0).normalized();
    Vec3 y = rotation.col(1);
    y = (y - x * dot(x, y)).normalized();
    Vec3 z = cross(x, y);
    return Mat3::fromColumns(x, y, z);
}

namespace {

// Small-angle rotation matrix from an angular velocity vector (Rodrigues).
Mat3 expMap(const Vec3& omega) {
    const float angle = omega.length();
    if (angle < 1e-8f) {
        return Mat3::identity();
    }
    const Vec3 axis = omega / angle;
    const float c = std::cos(angle);
    const float s = std::sin(angle);
    const float t = 1.f - c;
    return Mat3::fromColumns(Vec3(t * axis.x * axis.x + c, t * axis.x * axis.y + s * axis.z,
                                  t * axis.x * axis.z - s * axis.y),
                             Vec3(t * axis.x * axis.y - s * axis.z, t * axis.y * axis.y + c,
                                  t * axis.y * axis.z + s * axis.x),
                             Vec3(t * axis.x * axis.z + s * axis.y, t * axis.y * axis.z - s * axis.x,
                                  t * axis.z * axis.z + c));
}

// Yaw extracted from a rotation matrix around world Y.
float yawOf(const Mat3& r) { return std::atan2(r(0, 2), r(0, 0)); }

}  // namespace

void ImuOdometry::reset(const Pose& seed) {
    basePose_ = seed;
    baseTimestamp_ = 0.0;
    deltaRotation_ = Mat3::identity();
    lastImuTimestamp_ = 0.0;
    drift_ = 0.f;
    initialized_ = true;
}

void ImuOdometry::addImu(const ImuSample& sample) {
    if (!initialized_) return;
    if (lastImuTimestamp_ <= 0.0) {
        lastImuTimestamp_ = sample.timestampSeconds;
        return;
    }
    const double dt = sample.timestampSeconds - lastImuTimestamp_;
    if (dt <= 0.0 || dt > 0.1) {  // ignore gaps / duplicates
        lastImuTimestamp_ = sample.timestampSeconds;
        return;
    }
    lastImuTimestamp_ = sample.timestampSeconds;
    const Mat3 step = expMap(sample.angularVelocity * static_cast<float>(dt));
    deltaRotation_ = orthonormalize(deltaRotation_ * step);
}

void ImuOdometry::addPose(const Pose& pose, double timestampSeconds) {
    if (!initialized_) {
        reset(pose);
        baseTimestamp_ = timestampSeconds;
        return;
    }
    // Compare the IMU-predicted yaw with ARCore's yaw to expose drift.
    const Mat3 predicted = orthonormalize(basePose_.rotation * deltaRotation_);
    drift_ = degrees(std::abs(wrapAngle(yawOf(predicted) - yawOf(pose.rotation))));

    basePose_ = pose;
    baseTimestamp_ = timestampSeconds;
    deltaRotation_ = Mat3::identity();
}

Pose ImuOdometry::predictedPose() const {
    if (!initialized_) return Pose();
    Pose out = basePose_;
    out.rotation = orthonormalize(basePose_.rotation * deltaRotation_);
    return out;
}

float ImuOdometry::driftDegrees() const { return drift_; }

void smoothPoseChain(std::vector<PoseSample>& chain, int iterations, float lambda) {
    if (chain.size() < 3 || iterations <= 0) return;
    lambda = clampf(lambda, 0.f, 1.f);
    std::vector<Pose> next(chain.size());

    for (int iter = 0; iter < iterations; ++iter) {
        next = std::vector<Pose>(chain.size());
        // Endpoints are anchored to the tracked poses.
        next.front() = chain.front().pose;
        next.back() = chain.back().pose;
        for (size_t i = 1; i + 1 < chain.size(); ++i) {
            const Pose& a = chain[i - 1].pose;
            const Pose& b = chain[i].pose;
            const Pose& c = chain[i + 1].pose;
            const Vec3 avgT = (a.translation + b.translation + c.translation) / 3.f;
            // Blend on rotations column-by-column then re-orthonormalise.
            const Vec3 col0 = (a.rotation.col(0) + b.rotation.col(0) + c.rotation.col(0)) / 3.f;
            const Vec3 col1 = (a.rotation.col(1) + b.rotation.col(1) + c.rotation.col(1)) / 3.f;
            Mat3 avgR = orthonormalize(Mat3::fromColumns(col0, col1, cross(col0, col1)));
            Pose blended;
            blended.translation = lerp(b.translation, avgT, lambda);
            // Slerp would be better; orthogonal blending is adequate for the
            // small per-step angles in a 30 fps trace.
            blended.rotation = orthonormalize(
                Mat3::fromColumns(lerp(b.rotation.col(0), avgR.col(0), lambda),
                                  lerp(b.rotation.col(1), avgR.col(1), lambda),
                                  lerp(b.rotation.col(2), avgR.col(2), lambda)));
            next[i] = blended;
        }
        for (size_t i = 0; i < chain.size(); ++i) chain[i].pose = next[i];
    }
}

}  // namespace mscan
