// Renders depth maps of a synthetic room (a box seen from inside) so the TSDF
// pipeline can be validated without an ARCore device.
#include "synthetic_room.h"

#include <cmath>
#include <cstring>
#include <vector>

namespace mscan_test {

using namespace mscan;

namespace {

// Ray/box intersection. Returns the distance to the exit point (looking from
// inside), or `maxDepth` when the ray leaves through a hole.
float rayBoxDistance(const Vec3& origin, const Vec3& dir, const Vec3& boxMin,
                     const Vec3& boxMax) {
    float tmax = 1e9f;
    const float o[3] = {origin.x, origin.y, origin.z};
    const float d[3] = {dir.x, dir.y, dir.z};
    const float bmin[3] = {boxMin.x, boxMin.y, boxMin.z};
    const float bmax[3] = {boxMax.x, boxMax.y, boxMax.z};
    for (int i = 0; i < 3; ++i) {
        if (std::abs(d[i]) < 1e-8f) continue;
        const float t1 = (bmin[i] - o[i]) / d[i];
        const float t2 = (bmax[i] - o[i]) / d[i];
        const float t = std::max(t1, t2);
        tmax = std::min(tmax, t);
    }
    return tmax;
}

}  // namespace

std::vector<float> renderRoomDepth(const Pose& pose, const Intrinsics& k, int width, int height,
                                   const Vec3& boxMin, const Vec3& boxMax) {
    std::vector<float> depth(static_cast<size_t>(width) * height, 0.f);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const Vec3 dirCamera((static_cast<float>(x) - k.cx) / k.fx,
                                 (static_cast<float>(y) - k.cy) / k.fy, 1.f);
            // Do NOT normalise: the ray parameter t is then exactly the
            // camera-space z depth the TSDF integrator expects.
            const Vec3 dirWorld = pose.rotation.apply(dirCamera);
            const float t = rayBoxDistance(pose.translation, dirWorld, boxMin, boxMax);
            depth[static_cast<size_t>(y) * width + x] = t < 25.f ? t : 0.f;
        }
    }
    return depth;
}

std::vector<uint8_t> renderRoomColor(const Pose& pose, const Intrinsics& k, int width, int height,
                                     const Vec3& boxMin, const Vec3& boxMax) {
    std::vector<uint8_t> rgba(static_cast<size_t>(width) * height * 4, 0);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const Vec3 dirCamera((static_cast<float>(x) - k.cx) / k.fx,
                                 (static_cast<float>(y) - k.cy) / k.fy, 1.f);
            const Vec3 dirWorld = pose.rotation.apply(dirCamera);
            const float t = rayBoxDistance(pose.translation, dirWorld, boxMin, boxMax);
            const Vec3 hit = pose.translation + dirWorld * t;
            const Vec3 rel = (hit - boxMin) * Vec3(1.f / (boxMax.x - boxMin.x),
                                                   1.f / (boxMax.y - boxMin.y),
                                                   1.f / (boxMax.z - boxMin.z));
            // Bright pastel walls, checkerboard floor.
            uint8_t r, g, b;
            if (rel.y < 0.02f) {
                const int checker = (static_cast<int>(rel.x * 8.f) +
                                     static_cast<int>(rel.z * 8.f)) & 1;
                r = checker ? 210 : 90;
                g = checker ? 205 : 90;
                b = checker ? 200 : 95;
            } else {
                r = static_cast<uint8_t>(120 + 100 * rel.x);
                g = static_cast<uint8_t>(120 + 100 * rel.y);
                b = static_cast<uint8_t>(120 + 100 * rel.z);
            }
            const size_t idx = (static_cast<size_t>(y) * width + x) * 4;
            rgba[idx + 0] = r;
            rgba[idx + 1] = g;
            rgba[idx + 2] = b;
            rgba[idx + 3] = 255;
        }
    }
    return rgba;
}

std::vector<Pose> orbitPoses(const Vec3& centre, float radius, int count, float heightWave) {
    std::vector<Pose> poses;
    poses.reserve(count);
    for (int i = 0; i < count; ++i) {
        const float t = static_cast<float>(i) / static_cast<float>(count);
        const float angle = t * 2.f * kPi;
        // Look inwards towards the centre from a circle.
        const Vec3 eye(centre.x + radius * std::cos(angle), centre.y + heightWave * std::sin(angle * 2.f),
                       centre.z + radius * std::sin(angle));
        const Vec3 forward = (centre - eye).normalized();
        const Vec3 worldUp(0.f, 1.f, 0.f);
        const Vec3 right = cross(worldUp, forward).normalized();
        const Vec3 up = cross(forward, right);
        Pose p;
        // Core convention: camera looks along local +Z, so columns are
        // (right, up, forward) — a right-handed basis.
        p.rotation = Mat3::fromColumns(right, up, forward);
        p.translation = eye;
        poses.push_back(p);
    }
    return poses;
}

}  // namespace mscan_test
