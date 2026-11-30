#include "mscan/floor_detector.h"

#include <algorithm>
#include <cmath>
#include <random>

namespace mscan {
namespace {

std::mt19937& rng() {
    static std::mt19937 engine(0xC0FFEEu);
    return engine;
}

Plane fitPlaneFromPoints(const Vec3& a, const Vec3& b, const Vec3& c) {
    Plane plane;
    const Vec3 n = cross(b - a, c - a).normalized();
    if (n.lengthSquared() < 0.5f) {
        plane.inlierRatio = -1.f;
        return plane;
    }
    plane.normal = n;
    plane.offset = -dot(n, a);
    plane.centroid = (a + b + c) / 3.f;
    return plane;
}

int countInliers(const PointCloud& cloud, const Plane& plane, float threshold) {
    int inliers = 0;
    for (const Vec3& p : cloud.positions) {
        if (std::abs(dot(plane.normal, p) + plane.offset) < threshold) ++inliers;
    }
    return inliers;
}

}  // namespace

FloorResult detectRoomPlanes(const PointCloud& cloud, int maxPlanes, float distanceThreshold,
                             int iterations) {
    FloorResult result;
    if (cloud.size() < 64) return result;

    const size_t n = cloud.positions.size();
    // Work on a decimated copy for speed; refine the best plane on full data.
    PointCloud sample;
    sample.positions = cloud.positions;
    sample.voxelDownsample(0.04f);
    if (sample.size() < 32) sample.positions = cloud.positions;
    const size_t m = sample.positions.size();

    std::uniform_int_distribution<size_t> pick(0, m - 1);
    std::vector<bool> used(sample.positions.size(), false);
    std::vector<Plane> found;

    for (int planeIdx = 0; planeIdx < maxPlanes; ++planeIdx) {
        Plane best;
        int bestInliers = 0;
        for (int it = 0; it < iterations; ++it) {
            size_t i0, i1, i2;
            int guard = 0;
            do {
                i0 = pick(rng());
                i1 = pick(rng());
                i2 = pick(rng());
                ++guard;
            } while ((used[i0] || used[i1] || used[i2] || i0 == i1 || i1 == i2 || i0 == i2) &&
                     guard < 32);
            if (i0 == i1 || i1 == i2 || i0 == i2) continue;
            Plane candidate = fitPlaneFromPoints(sample.positions[i0], sample.positions[i1],
                                                 sample.positions[i2]);
            if (candidate.inlierRatio < 0.f) continue;
            const int inliers = countInliers(cloud, candidate, distanceThreshold);
            if (inliers > bestInliers) {
                bestInliers = inliers;
                best = candidate;
            }
        }
        if (bestInliers < 64 || bestInliers < static_cast<int>(n * 0.08f)) break;
        best.inlierRatio = static_cast<float>(bestInliers) / static_cast<float>(n);
        found.push_back(best);

        for (size_t i = 0; i < m; ++i) {
            if (std::abs(dot(best.normal, sample.positions[i]) + best.offset) <
                distanceThreshold * 2.f) {
                used[i] = true;
            }
        }
    }
    if (found.empty()) return result;

    // Classify: horizontal planes (normal near +-Y) are floor/ceiling, others walls.
    for (const Plane& p : found) {
        const float upness = std::abs(p.normal.y);
        if (upness > 0.85f) {
            // The floor is the horizontal plane with the lowest centroid.
            Plane norm = p;
            if (norm.normal.y < 0.f) {
                norm.normal = -norm.normal;
                norm.offset = -norm.offset;
            }
            if (!result.found || norm.centroid.y < result.floor.centroid.y) {
                if (result.found) {
                    result.ceiling = result.floor;
                } else {
                    result.ceiling = norm;
                }
                result.floor = norm;
                result.found = true;
            } else if (norm.centroid.y > result.ceiling.centroid.y) {
                result.ceiling = norm;
            }
        } else {
            // Wipe the sign ambiguity so the normal points towards the centre.
            Plane wall = p;
            if (dot(wall.normal, wall.centroid) > 0.f) {
                wall.normal = -wall.normal;
                wall.offset = -wall.offset;
            }
            result.walls.push_back(wall);
        }
    }
    if (result.found) result.floorHeight = result.floor.centroid.y;
    return result;
}

Pose makeFloorAlignment(const Plane& floor) {
    // Rotation that maps `floor.normal` to +Y.
    const Vec3 from = floor.normal.normalized();
    const Vec3 to(0.f, 1.f, 0.f);
    const float cosAngle = clampf(dot(from, to), -1.f, 1.f);
    Mat3 rotation;
    if (cosAngle > 0.9999f) {
        rotation = Mat3::identity();
    } else if (cosAngle < -0.9999f) {
        rotation = Mat3::fromColumns(Vec3(1.f, 0.f, 0.f), Vec3(0.f, -1.f, 0.f),
                                     Vec3(0.f, 0.f, -1.f));
    } else {
        const Vec3 axis = cross(from, to).normalized();
        const float angle = std::acos(cosAngle);
        const float c = std::cos(angle);
        const float s = std::sin(angle);
        const float t = 1.f - c;
        rotation = Mat3::fromColumns(
            Vec3(t * axis.x * axis.x + c, t * axis.x * axis.y + s * axis.z,
                 t * axis.x * axis.z - s * axis.y),
            Vec3(t * axis.x * axis.y - s * axis.z, t * axis.y * axis.y + c,
                 t * axis.y * axis.z + s * axis.x),
            Vec3(t * axis.x * axis.z + s * axis.y, t * axis.y * axis.z - s * axis.x,
                 t * axis.z * axis.z + c));
    }
    // Translation so that the (now horizontal) floor plane passes through y = 0.
    // With n normalised: plane(p) = dot(n, p) + offset = 0, so the floor height
    // is h = -offset when n points up. After rotating n to +Y the plane sits at
    // y = h and must be shifted by -h.
    const Vec3 n = floor.normal.normalized();
    const float height = -floor.offset / std::max(1e-6f, n.length());
    const float heightAfterRotation = (n.y < 0.f) ? -height : height;
    Pose alignment;
    alignment.rotation = rotation;
    alignment.translation = Vec3(0.f, -heightAfterRotation, 0.f);
    return alignment;
}

}  // namespace mscan
