#pragma once
// PLY export for meshes (with optional per-vertex colour) and coloured point
// clouds. Tested against MeshLab / CloudCompare parsers.

#include <string>

#include "mscan/mesh.h"
#include "mscan/point_cloud.h"

namespace mscan {

struct PlyWriteOptions {
    bool binary = true;        // binary_little_endian vs ascii
    bool writeColors = true;   // uchar rgb per vertex
    bool writeNormals = false; // extra nx/ny/nz floats
    std::string comment = "MonoScan3D export";
};

bool writePlyMesh(const Mesh& mesh, const std::string& path,
                  const PlyWriteOptions& options = {});

// Convenience: point cloud with per-vertex colours (uint8, 0..255).
bool writePlyPoints(const PointCloud& cloud, const std::string& path,
                    bool binary = true, const std::string& comment = "MonoScan3D export");

}  // namespace mscan
