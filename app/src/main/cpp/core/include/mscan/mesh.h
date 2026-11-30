#pragma once
// Indexed triangle mesh used everywhere in the reconstruction pipeline.

#include <cstdint>
#include <string>
#include <vector>

#include "mscan/math3d.h"

namespace mscan {

class Mesh {
public:
    std::vector<Vec3> positions;
    std::vector<Vec3> normals;  // optional
    std::vector<Vec2> uvs;      // optional
    std::vector<Vec3> colors;   // optional vertex colours, linear 0..1
    std::vector<uint32_t> indices;

    void clear();
    size_t vertexCount() const { return positions.size(); }
    size_t triangleCount() const { return indices.size() / 3; }
    bool empty() const { return positions.empty() || indices.size() < 3; }

    bool hasNormals() const { return normals.size() == positions.size(); }
    bool hasUvs() const { return uvs.size() == positions.size(); }
    bool hasColors() const { return colors.size() == positions.size(); }

    void append(const Mesh& other);
    void transform(const Pose& pose);

    Bounds3 bounds() const;

    // Area-weighted smooth normals, overwriting existing normals.
    void computeNormals();

    // Sum of triangle areas in m^2.
    float surfaceArea() const;

    // Signed volume (valid for closed, consistently-wound meshes).
    float signedVolume() const;

    void removeDegenerateTriangles(float epsilon = 1e-10f);

    // Drops vertices referenced by no triangle and compacts the arrays.
    void removeUnreferencedVertices();

    // Merges vertices closer than `epsilon` using a spatial hash.
    void weldVertices(float epsilon = 1e-5f);

    bool writeObj(const std::string& path) const;
};

}  // namespace mscan
