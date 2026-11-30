#include "mscan/mesh.h"

#include <algorithm>
#include <fstream>
#include <numeric>
#include <unordered_map>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "Mesh";

struct Key {
    int64_t x = 0, y = 0, z = 0;
    bool operator==(const Key& o) const { return x == o.x && y == o.y && z == o.z; }
};

struct KeyHash {
    size_t operator()(const Key& k) const {
        size_t h = std::hash<int64_t>{}(k.x);
        h ^= std::hash<int64_t>{}(k.y) + 0x9e3779b97f4a7c15ull + (h << 6) + (h >> 2);
        h ^= std::hash<int64_t>{}(k.z) + 0x9e3779b97f4a7c15ull + (h << 6) + (h >> 2);
        return h;
    }
};

}  // namespace

void Mesh::clear() {
    positions.clear();
    normals.clear();
    uvs.clear();
    colors.clear();
    indices.clear();
}

void Mesh::append(const Mesh& other) {
    const uint32_t offset = static_cast<uint32_t>(positions.size());
    positions.insert(positions.end(), other.positions.begin(), other.positions.end());
    indices.reserve(indices.size() + other.indices.size());
    for (uint32_t i : other.indices) indices.push_back(i + offset);
    normals.insert(normals.end(), other.normals.begin(), other.normals.end());
    uvs.insert(uvs.end(), other.uvs.begin(), other.uvs.end());
    colors.insert(colors.end(), other.colors.begin(), other.colors.end());
}

void Mesh::transform(const Pose& pose) {
    for (Vec3& p : positions) p = pose.transformPoint(p);
    for (Vec3& n : normals) n = pose.rotation.apply(n).normalized();
}

Bounds3 Mesh::bounds() const {
    Bounds3 b;
    for (const Vec3& p : positions) b.expand(p);
    return b;
}

void Mesh::computeNormals() {
    normals.assign(positions.size(), Vec3(0.f));
    for (size_t t = 0; t + 2 < indices.size(); t += 3) {
        const uint32_t i0 = indices[t], i1 = indices[t + 1], i2 = indices[t + 2];
        if (i0 >= positions.size() || i1 >= positions.size() || i2 >= positions.size()) continue;
        const Vec3& a = positions[i0];
        const Vec3& b = positions[i1];
        const Vec3& c = positions[i2];
        const Vec3 n = cross(b - a, c - a);  // unnormalised => area weighted
        normals[i0] += n;
        normals[i1] += n;
        normals[i2] += n;
    }
    for (Vec3& n : normals) {
        n = n.normalized();
        if (n.lengthSquared() < 0.5f) n = Vec3(0.f, 1.f, 0.f);
    }
}

float Mesh::surfaceArea() const {
    float area = 0.f;
    for (size_t t = 0; t + 2 < indices.size(); t += 3) {
        const Vec3& a = positions[indices[t]];
        const Vec3& b = positions[indices[t + 1]];
        const Vec3& c = positions[indices[t + 2]];
        area += 0.5f * cross(b - a, c - a).length();
    }
    return area;
}

float Mesh::signedVolume() const {
    double volume = 0.0;
    for (size_t t = 0; t + 2 < indices.size(); t += 3) {
        const Vec3& a = positions[indices[t]];
        const Vec3& b = positions[indices[t + 1]];
        const Vec3& c = positions[indices[t + 2]];
        volume += static_cast<double>(dot(a, cross(b, c))) / 6.0;
    }
    return static_cast<float>(volume);
}

void Mesh::removeDegenerateTriangles(float epsilon) {
    std::vector<uint32_t> out;
    out.reserve(indices.size());
    for (size_t t = 0; t + 2 < indices.size(); t += 3) {
        const uint32_t i0 = indices[t], i1 = indices[t + 1], i2 = indices[t + 2];
        if (i0 == i1 || i1 == i2 || i0 == i2) continue;
        const Vec3& a = positions[i0];
        const Vec3& b = positions[i1];
        const Vec3& c = positions[i2];
        if (cross(b - a, c - a).lengthSquared() < epsilon) continue;
        out.push_back(i0);
        out.push_back(i1);
        out.push_back(i2);
    }
    indices.swap(out);
}

void Mesh::removeUnreferencedVertices() {
    std::vector<uint32_t> remap(positions.size(), UINT32_MAX);
    std::vector<uint32_t> newIndices;
    newIndices.reserve(indices.size());
    uint32_t nextNew = 0;
    for (uint32_t& idx : indices) {
        if (idx >= positions.size()) continue;
        if (remap[idx] == UINT32_MAX) remap[idx] = nextNew++;
        newIndices.push_back(remap[idx]);
    }

    if (nextNew == positions.size()) {
        indices.swap(newIndices);
        return;
    }

    std::vector<Vec3> newPositions(nextNew);
    std::vector<Vec3> newNormals(hasNormals() ? nextNew : 0);
    std::vector<Vec2> newUvs(hasUvs() ? nextNew : 0);
    std::vector<Vec3> newColors(hasColors() ? nextNew : 0);
    for (size_t old = 0; old < positions.size(); ++old) {
        if (remap[old] == UINT32_MAX) continue;
        const uint32_t dst = remap[old];
        newPositions[dst] = positions[old];
        if (!newNormals.empty()) newNormals[dst] = normals[old];
        if (!newUvs.empty()) newUvs[dst] = uvs[old];
        if (!newColors.empty()) newColors[dst] = colors[old];
    }
    positions.swap(newPositions);
    normals.swap(newNormals);
    uvs.swap(newUvs);
    colors.swap(newColors);
    indices.swap(newIndices);
}

void Mesh::weldVertices(float epsilon) {
    if (positions.empty() || epsilon <= 0.f) return;
    const float inv = 1.f / epsilon;
    std::unordered_map<Key, uint32_t, KeyHash> grid;
    grid.reserve(positions.size());

    std::vector<uint32_t> remap(positions.size(), UINT32_MAX);
    uint32_t nextNew = 0;
    for (size_t i = 0; i < positions.size(); ++i) {
        const Vec3& p = positions[i];
        const Key key{static_cast<int64_t>(std::llround(p.x * inv)),
                      static_cast<int64_t>(std::llround(p.y * inv)),
                      static_cast<int64_t>(std::llround(p.z * inv))};
        const auto it = grid.find(key);
        if (it == grid.end()) {
            remap[i] = nextNew;
            grid.emplace(key, nextNew++);
        } else {
            remap[i] = it->second;
        }
    }
    if (nextNew == positions.size()) return;

    std::vector<Vec3> newPositions(nextNew);
    std::vector<Vec3> newNormals(hasNormals() ? nextNew : 0);
    std::vector<Vec2> newUvs(hasUvs() ? nextNew : 0);
    std::vector<Vec3> newColors(hasColors() ? nextNew : 0);
    std::vector<uint32_t> counts(nextNew, 0);
    for (size_t i = 0; i < positions.size(); ++i) {
        const uint32_t dst = remap[i];
        newPositions[dst] += positions[i];
        if (!newNormals.empty()) newNormals[dst] += normals[i];
        if (!newUvs.empty()) newUvs[dst] += uvs[i];
        if (!newColors.empty()) newColors[dst] += colors[i];
        counts[dst]++;
    }
    for (uint32_t i = 0; i < nextNew; ++i) {
        const float invc = 1.f / static_cast<float>(std::max(1u, counts[i]));
        newPositions[i] = newPositions[i] * invc;
        if (!newNormals.empty()) newNormals[i] = newNormals[i].normalized();
        if (!newUvs.empty()) newUvs[i] = newUvs[i] * invc;
        if (!newColors.empty()) newColors[i] = newColors[i] * invc;
    }

    for (uint32_t& idx : indices) idx = remap[idx];
    positions.swap(newPositions);
    normals.swap(newNormals);
    uvs.swap(newUvs);
    colors.swap(newColors);
}

bool Mesh::writeObj(const std::string& path) const {
    std::ofstream out(path);
    if (!out) {
        MSCAN_LOG_ERROR(kTag, "cannot open %s for writing", path.c_str());
        return false;
    }
    out << "# MonoScan3D OBJ export\n";
    out << "o scan_mesh\n";
    out.setf(std::ios::fixed);
    out.precision(6);
    for (const Vec3& p : positions) out << "v " << p.x << ' ' << p.y << ' ' << p.z << '\n';
    for (const Vec2& uv : uvs) out << "vt " << uv.x << ' ' << uv.y << '\n';
    for (const Vec3& n : normals) out << "vn " << n.x << ' ' << n.y << ' ' << n.z << '\n';

    const bool uv = hasUvs();
    const bool normal = hasNormals();
    for (size_t t = 0; t + 2 < indices.size(); t += 3) {
        out << 'f';
        for (int k = 0; k < 3; ++k) {
            const uint32_t idx = indices[t + static_cast<size_t>(k)] + 1;
            out << ' ' << idx;
            if (uv || normal) {
                out << '/';
                if (uv) out << idx;
                out << '/';
                if (normal) out << idx;
            }
        }
        out << '\n';
    }
    return static_cast<bool>(out);
}

}  // namespace mscan
