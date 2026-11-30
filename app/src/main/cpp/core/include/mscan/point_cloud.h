#pragma once
// CPU point cloud with optional per-point colours (linear 0..1) and optional
// per-point sensor origins (used to orient estimated normals).

#include <cstdint>
#include <string>
#include <vector>

#include "mscan/math3d.h"

namespace mscan {

class PointCloud {
public:
    std::vector<Vec3> positions;
    std::vector<Vec3> colors;   // linear RGB, 0..1 — empty when unavailable
    std::vector<Vec3> origins;  // camera centre that observed the point
    std::vector<Vec3> normals;  // estimated offline, empty until needed

    void clear();
    void reserve(size_t count);
    size_t size() const { return positions.size(); }
    bool empty() const { return positions.empty(); }

    void push(const Vec3& position, const Vec3& color = Vec3(1.f));

    // Order used by the radar overlay and tests: position, colour.
    void push(const Vec3& position, const Vec3& color, const Vec3& origin);
    void append(const PointCloud& other);

    void transform(const Pose& pose);
    void removeInvalid();
    Bounds3 bounds() const;

    // Uniform random subset (deterministic for a given seed).
    void randomDownsample(size_t maxPoints, uint32_t seed = 0x5EED5EEDu);

    // Averages positions/colours/origins falling into the same voxel.
    void voxelDownsample(float voxelSize);

    // Removes points whose k-neighbourhood is unusually sparse (scan noise).
    void statisticalOutlierFilter(int neighbours = 8, float stdRatio = 2.5f);

    // PCA normals + sensor-origin orientation (falls back to +Y if no origins).
    void estimateNormals(int neighbours = 12);

    // Reorients an existing normal field so that it faces the sensor origins.
    void orientNormalsToOrigins();

    bool writePly(const std::string& path, bool binary = true) const;
    bool readPly(const std::string& path);
};

}  // namespace mscan
