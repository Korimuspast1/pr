#pragma once
// Dual "surface nets" isosurface extraction over the TSDF volume.
//
// This is a marching-cubes-family extractor: it is a dual method (one vertex per
// voxel cell) which is significantly cheaper on mobile than the classic
// 256-case marching cubes table while producing smoother, well-shaped output
// for room-scale scans. Vertex normals are obtained from the SDF gradient.

#include "mscan/mesh.h"

namespace mscan {

class TsdfVolume;

// Extracts the iso-surface of `volume` into `out`.
// Returns the number of generated triangles.
size_t extractSurfaceNets(const TsdfVolume& volume, Mesh& out);

}  // namespace mscan
