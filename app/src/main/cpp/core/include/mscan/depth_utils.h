#pragma once
// Depth image helpers: bilateral filtering, depth->point-cloud lifting and
// conversion between ARCore raw (uint16 mm) and float metres.

#include <cstdint>

#include "mscan/math3d.h"
#include "mscan/point_cloud.h"
#include "mscan/tsdf_volume.h"

namespace mscan {

// Edge-preserving bilateral filter. `sigmaSpace` is in pixels, `sigmaRange` in
// metres. Zero depth values are treated as invalid and preserved.
void bilateralFilterDepth(const float* in, int width, int height, float* out, int radius = 2,
                          float sigmaSpace = 2.5f, float sigmaRange = 0.05f);

// Median filter, useful for ToF sensors with heavy salt & pepper noise.
void medianFilterDepth(const float* in, int width, int height, float* out, int radius = 1);

// Converts ARCore raw depth (uint16 millimetres, 0 = unknown) to float metres.
void depth16ToFloat(const uint16_t* in, size_t count, float* out, float millimetreScale = 0.001f);

// Lifts a depth map into a world-space point cloud. `pixelStride` decimates.
void depthToPointCloud(const DepthFrame& frame, PointCloud& out, int pixelStride = 2,
                       bool colorize = true, const ColorFrame* color = nullptr);

// Approximate normal of a depth map pixel using neighbouring rays (camera space).
bool depthPixelNormal(const DepthFrame& frame, int x, int y, Vec3& normal);

}  // namespace mscan
