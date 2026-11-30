#pragma once

#include <vector>

#include "mscan/math3d.h"
#include "mscan/tsdf_volume.h"

namespace mscan_test {

// Depth (metres) of a box-interior scene rendered from `pose`.
std::vector<float> renderRoomDepth(const mscan::Pose& pose, const mscan::Intrinsics& k,
                                   int width, int height, const mscan::Vec3& boxMin,
                                   const mscan::Vec3& boxMax);

// Matching RGBA image.
std::vector<uint8_t> renderRoomColor(const mscan::Pose& pose, const mscan::Intrinsics& k,
                                     int width, int height, const mscan::Vec3& boxMin,
                                     const mscan::Vec3& boxMax);

// Camera poses on a circle, looking at `centre`.
std::vector<mscan::Pose> orbitPoses(const mscan::Vec3& centre, float radius, int count,
                                    float heightWave);

}  // namespace mscan_test
