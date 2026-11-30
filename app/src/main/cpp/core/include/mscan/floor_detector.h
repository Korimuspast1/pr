#pragma once
// Floor and wall plane detection so measurements snap to real surfaces and the
// scan can be auto-levelled to gravity.

#include <vector>

#include "mscan/math3d.h"
#include "mscan/point_cloud.h"

namespace mscan {

struct Plane {
    Vec3 normal{0.f, 1.f, 0.f};
    float offset = 0.f;  // plane: dot(normal, p) + offset = 0
    float inlierRatio = 0.f;
    Vec3 centroid;
};

struct FloorResult {
    bool found = false;
    Plane floor;
    Plane ceiling;
    std::vector<Plane> walls;
    float floorHeight = 0.f;  // y of the floor plane in scan space
};

// RANSAC plane extraction on a coloured point cloud.
FloorResult detectRoomPlanes(const PointCloud& cloud, int maxPlanes = 6,
                             float distanceThreshold = 0.02f, int iterations = 200);

// Rotates a pose/cloud so the floor normal becomes +Y and the floor sits at y=0.
Pose makeFloorAlignment(const Plane& floor);

}  // namespace mscan
