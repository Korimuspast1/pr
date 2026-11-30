#pragma once
// Post-processing operations applied after a scan is finalised:
//   * quadric-error-metric decimation (Garland & Heckbert)
//   * Laplacian smoothing that preserves open boundaries
//   * boundary hole filling for small gaps left by the TSDF truncation
//   * normal repair & orientation cleanup

#include <cstddef>
#include <functional>

#include "mscan/mesh.h"

namespace mscan {

struct DecimateOptions {
    // Target triangle count after decimation (0 = use targetRatio).
    size_t targetTriangles = 0;
    // Fraction of triangles to keep, 0..1 (used when targetTriangles == 0).
    float targetRatio = 0.5f;
    // Reject a collapse if it flips a triangle normal by more than this cosine.
    float normalFlipCosine = 0.2f;
    bool preserveBoundary = true;
};

// Quadric error metric edge-collapse decimation. Keeps the largest connected
// component untouched and never produces non-manifold edges.
size_t decimateQuadric(Mesh& mesh, const DecimateOptions& options = {});

struct SmoothOptions {
    int iterations = 4;
    float lambda = 0.5f;        // 0..1
    bool preserveBoundary = true;
    bool tangentialOnly = true; // avoids shrinking flat surfaces
};

void laplacianSmooth(Mesh& mesh, const SmoothOptions& options = {});

struct HoleFillOptions {
    size_t maxHoleEdges = 128;
    bool smoothFilled = true;
};

// Fills boundary loops with a triangle fan around the loop centroid.
// Returns the number of holes closed.
size_t fillBoundaryHoles(Mesh& mesh, const HoleFillOptions& options = {});

// Removes connected components smaller than `minTriangles` (sensor flyers).
size_t removeSmallComponents(Mesh& mesh, size_t minTriangles = 24);

// Makes all triangle windings consistent with the vertex normals and flips
// components that are mostly inward-facing. Returns triangles flipped.
size_t orientOutwards(Mesh& mesh);

// Re-computes smooth vertex normals.
void recomputeNormals(Mesh& mesh);

}  // namespace mscan
