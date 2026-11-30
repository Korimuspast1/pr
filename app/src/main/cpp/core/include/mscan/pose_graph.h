#pragma once
// High-frequency IMU odometry + pose graph smoothing.
//
// ARCore already provides visual-inertial tracking; this module fills the gaps:
//   * dead-reckons between ARCore poses using the gyroscope (60–400 Hz), which
//     keeps the radar overlay smooth during fast motion,
//   * detects drift from the disagreement between IMU heading and ARCore yaw,
//   * smooths the pose trace offline (Laplacian on the SE(3) manifold) so the
//     final mesh does not show visible kinks where tracking corrected itself.

#include <array>
#include <cstdint>
#include <deque>
#include <vector>

#include "mscan/math3d.h"

namespace mscan {

struct ImuSample {
    double timestampSeconds = 0.0;
    Vec3 angularVelocity;  // rad/s, device frame
    Vec3 linearAcceleration;  // m/s^2, device frame (gravity included)
};

struct PoseSample {
    double timestampSeconds = 0.0;
    Pose pose;
    uint32_t keyframeId = 0;
};

// Fuses gyroscope samples into a rotation estimate between pose updates.
class ImuOdometry {
public:
    void reset(const Pose& seed);
    void addImu(const ImuSample& sample);
    // Re-anchors the rotation estimate when a new ARCore pose arrives.
    void addPose(const Pose& pose, double timestampSeconds);

    // Extrapolated pose at the latest IMU timestamp.
    Pose predictedPose() const;
    float driftDegrees() const;  // |predicted-yaw - arcore-yaw|
    bool initialized() const { return initialized_; }

private:
    bool initialized_ = false;
    Pose basePose_;
    double baseTimestamp_ = 0.0;
    Mat3 deltaRotation_;
    double lastImuTimestamp_ = 0.0;
    float drift_ = 0.f;
};

// Laplacian smoothing of a pose chain with fixed endpoints. Wraps the
// translations and re-orthonormalises rotations after each step.
void smoothPoseChain(std::vector<PoseSample>& chain, int iterations = 4, float lambda = 0.4f);

// Re-orthonormalises a rotation matrix (Gram-Schmidt) so long chains do not
// accumulate floating-point drift.
Mat3 orthonormalize(const Mat3& rotation);

}  // namespace mscan
