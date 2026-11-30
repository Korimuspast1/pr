#include "mscan/point_cloud.h"

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
#include <unordered_map>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "PointCloud";

struct Vec3Hash {
    size_t operator()(const Vec3& v) const {
        // FNV-1a over quantised coordinates is good enough for voxel keys.
        uint64_t h = 1469598103934665603ull;
        const auto mix = [&h](float f) {
            uint32_t bits;
            std::memcpy(&bits, &f, sizeof(bits));
            h ^= bits;
            h *= 1099511628211ull;
        };
        mix(v.x);
        mix(v.y);
        mix(v.z);
        return static_cast<size_t>(h);
    }
};

struct Vec3Eq {
    bool operator()(const Vec3& a, const Vec3& b) const {
        return a.x == b.x && a.y == b.y && a.z == b.z;
    }
};

struct Accum {
    Vec3 positionSum;
    Vec3 colorSum;
    Vec3 originSum;
    uint32_t count = 0;
    bool hasColor = false;
    bool hasOrigin = false;
};

}  // namespace

void PointCloud::clear() {
    positions.clear();
    colors.clear();
    origins.clear();
    normals.clear();
}

void PointCloud::reserve(size_t count) {
    positions.reserve(count);
    colors.reserve(count);
    origins.reserve(count);
    normals.reserve(count);
}

void PointCloud::push(const Vec3& position, const Vec3& color) {
    // Backfill so that `colors` is either empty or exactly per-position.
    if (colors.empty() && !positions.empty()) colors.assign(positions.size(), Vec3(1.f));
    positions.push_back(position);
    colors.push_back(color);
}

void PointCloud::push(const Vec3& position, const Vec3& color, const Vec3& origin) {
    if (colors.empty() && !positions.empty()) colors.assign(positions.size(), Vec3(1.f));
    if (origins.empty() && !positions.empty()) origins.assign(positions.size(), Vec3(0.f));
    positions.push_back(position);
    colors.push_back(color);
    origins.push_back(origin);
}

void PointCloud::append(const PointCloud& other) {
    positions.insert(positions.end(), other.positions.begin(), other.positions.end());
    colors.insert(colors.end(), other.colors.begin(), other.colors.end());
    // origins and normals are only kept when BOTH sides have them. Blindly
    // appending grew a 12-byte origin per point that nothing downstream could
    // use (the HUD and radar paths never allocate them), and callers that
    // downsample afterwards would silently drop them anyway. Keeping the
    // arrays consistent also prevents a size mismatch from being mistaken for
    // per-point data in voxelDownsample()/writePly().
    if (!origins.empty() && !other.origins.empty()) {
        origins.insert(origins.end(), other.origins.begin(), other.origins.end());
    } else {
        origins.clear();
    }
    if (!normals.empty() && !other.normals.empty()) {
        normals.insert(normals.end(), other.normals.begin(), other.normals.end());
    } else {
        normals.clear();
    }
}

void PointCloud::transform(const Pose& pose) {
    for (Vec3& p : positions) p = pose.transformPoint(p);
    for (Vec3& n : normals) n = pose.rotation.apply(n);
    for (Vec3& o : origins) o = pose.transformPoint(o);
}

void PointCloud::removeInvalid() {
    std::vector<size_t> keep;
    keep.reserve(positions.size());
    for (size_t i = 0; i < positions.size(); ++i) {
        const Vec3& p = positions[i];
        if (std::isfinite(p.x) && std::isfinite(p.y) && std::isfinite(p.z) &&
            p.lengthSquared() < 1e8f) {
            keep.push_back(i);
        }
    }
    if (keep.size() == positions.size()) return;

    const auto gather = [&keep](auto& vec) {
        using T = typename std::decay_t<decltype(vec)>::value_type;
        std::vector<T> out;
        if (vec.empty()) return out;
        out.reserve(keep.size());
        for (size_t i : keep) out.push_back(vec[i]);
        return out;
    };

    positions = gather(positions);
    colors = gather(colors);
    origins = gather(origins);
    normals = gather(normals);
}

Bounds3 PointCloud::bounds() const {
    Bounds3 b;
    for (const Vec3& p : positions) b.expand(p);
    return b;
}

void PointCloud::randomDownsample(size_t maxPoints, uint32_t seed) {
    if (positions.size() <= maxPoints || maxPoints == 0) return;

    // Deterministic xorshift shuffle of indices, keep first N.
    std::vector<uint32_t> idx(positions.size());
    for (size_t i = 0; i < idx.size(); ++i) idx[i] = static_cast<uint32_t>(i);
    uint32_t state = seed ? seed : 0x9E3779B9u;
    for (size_t i = idx.size(); i > 1; --i) {
        state ^= state << 13;
        state ^= state >> 17;
        state ^= state << 5;
        const size_t j = state % i;
        std::swap(idx[i - 1], idx[j]);
    }
    idx.resize(maxPoints);
    std::sort(idx.begin(), idx.end());

    const auto gather = [&idx](auto& vec) {
        using T = typename std::decay_t<decltype(vec)>::value_type;
        std::vector<T> out;
        if (vec.empty()) return out;
        out.reserve(idx.size());
        for (uint32_t i : idx) out.push_back(vec[i]);
        return out;
    };
    positions = gather(positions);
    colors = gather(colors);
    origins = gather(origins);
    normals = gather(normals);
}

void PointCloud::voxelDownsample(float voxelSize) {
    if (voxelSize <= 0.f || positions.empty()) return;

    std::unordered_map<Vec3, Accum, Vec3Hash, Vec3Eq> voxels;
    voxels.reserve(positions.size());

    for (size_t i = 0; i < positions.size(); ++i) {
        const Vec3& p = positions[i];
        const Vec3 key{std::floor(p.x / voxelSize), std::floor(p.y / voxelSize),
                       std::floor(p.z / voxelSize)};
        Accum& acc = voxels[key];
        acc.positionSum += p;
        if (i < colors.size()) {
            acc.colorSum += colors[i];
            acc.hasColor = true;
        }
        if (i < origins.size()) {
            acc.originSum += origins[i];
            acc.hasOrigin = true;
        }
        acc.count++;
    }

    const bool anyColor = !colors.empty();
    const bool anyOrigin = !origins.empty();

    positions.clear();
    colors.clear();
    origins.clear();
    normals.clear();
    positions.reserve(voxels.size());
    if (anyColor) colors.reserve(voxels.size());
    if (anyOrigin) origins.reserve(voxels.size());

    for (const auto& [key, acc] : voxels) {
        const float inv = 1.f / static_cast<float>(acc.count);
        positions.push_back(acc.positionSum * inv);
        if (anyColor) colors.push_back(acc.hasColor ? acc.colorSum * inv : Vec3(1.f));
        if (anyOrigin) origins.push_back(acc.hasOrigin ? acc.originSum * inv : Vec3(0.f));
    }
}

void PointCloud::statisticalOutlierFilter(int neighbours, float stdRatio) {
    const size_t n = positions.size();
    if (n < 16 || neighbours < 1) return;
    neighbours = std::min<int>(neighbours, static_cast<int>(n - 1));

    // Coarse grid so the naive kNN runs on ~10k points maximum.
    PointCloud coarse;
    coarse.positions = positions;
    coarse.colors = colors;
    coarse.origins = origins;
    coarse.voxelDownsample(0.02f);

    const size_t m = coarse.positions.size();
    if (m < 16) return;

    std::vector<float> meanDist(n, 0.f);
    for (size_t i = 0; i < n; ++i) {
        // Fixed-stride sampling keeps this O(n * neighbours) without a kd-tree.
        const size_t stride = std::max<size_t>(1, m / 512);
        std::vector<float> dists;
        dists.reserve(m / stride + 1);
        for (size_t j = 0; j < m; j += stride) {
            if (&coarse.positions[j] == &positions[i]) continue;
            dists.push_back((coarse.positions[j] - positions[i]).length());
        }
        if (dists.empty()) continue;
        const size_t k = std::min<size_t>(neighbours, dists.size());
        std::nth_element(dists.begin(), dists.begin() + static_cast<long>(k) - 1, dists.end());
        float sum = 0.f;
        for (size_t t = 0; t < k; ++t) sum += dists[t];
        meanDist[i] = sum / static_cast<float>(k);
    }

    double sum = 0.0;
    for (float d : meanDist) sum += d;
    const double mean = sum / static_cast<double>(n);
    double varSum = 0.0;
    for (float d : meanDist) varSum += (d - mean) * (d - mean);
    const double stddev = std::sqrt(varSum / static_cast<double>(n));
    const double cutoff = mean + static_cast<double>(stdRatio) * stddev;

    std::vector<size_t> keep;
    keep.reserve(n);
    for (size_t i = 0; i < n; ++i) {
        if (meanDist[i] <= cutoff) keep.push_back(i);
    }
    if (keep.size() == n) return;

    const auto gather = [&keep](auto& vec) {
        using T = typename std::decay_t<decltype(vec)>::value_type;
        std::vector<T> out;
        if (vec.empty()) return out;
        out.reserve(keep.size());
        for (size_t i : keep) out.push_back(vec[i]);
        return out;
    };
    positions = gather(positions);
    colors = gather(colors);
    origins = gather(origins);
    normals = gather(normals);

    MSCAN_LOG_DEBUG(kTag, "outlier filter removed %zu of %zu points", n - keep.size(), n);
}

void PointCloud::estimateNormals(int neighbours) {
    const size_t n = positions.size();
    normals.assign(n, Vec3(0.f, 1.f, 0.f));
    if (n < 3) return;
    neighbours = std::max(3, neighbours);

    // Coarse cloud limits neighbour search cost.
    PointCloud coarse;
    coarse.positions = positions;
    coarse.voxelDownsample(0.01f);
    const size_t m = coarse.positions.size();
    if (m < 3) return;

    for (size_t i = 0; i < n; ++i) {
        const Vec3& p = positions[i];
        const size_t stride = std::max<size_t>(1, m / 256);
        std::vector<std::pair<float, Vec3>> cand;
        cand.reserve(m / stride + 1);
        for (size_t j = 0; j < m; j += stride) {
            const Vec3 d = coarse.positions[j] - p;
            const float d2 = d.lengthSquared();
            if (d2 > 1e-8f) cand.emplace_back(d2, coarse.positions[j]);
        }
        if (cand.size() < 3) continue;
        const size_t k = std::min<size_t>(static_cast<size_t>(neighbours), cand.size());
        std::partial_sort(cand.begin(), cand.begin() + static_cast<long>(k), cand.end(),
                          [](const auto& a, const auto& b) { return a.first < b.first; });

        // Covariance of the neighbourhood; smallest eigenvector = normal.
        Vec3 mean(0.f);
        for (size_t t = 0; t < k; ++t) mean += cand[t].second;
        mean = mean / static_cast<float>(k);

        float xx = 0.f, xy = 0.f, xz = 0.f, yy = 0.f, yz = 0.f, zz = 0.f;
        for (size_t t = 0; t < k; ++t) {
            const Vec3 d = cand[t].second - mean;
            xx += d.x * d.x; xy += d.x * d.y; xz += d.x * d.z;
            yy += d.y * d.y; yz += d.y * d.z; zz += d.z * d.z;
        }
        const float inv = 1.f / static_cast<float>(k - 1);
        xx *= inv; xy *= inv; xz *= inv; yy *= inv; yz *= inv; zz *= inv;

        // Cross-product based normal estimation from the two dominant directions
        // is unstable; use power iteration on the covariance inverse instead:
        // repeatedly apply C to a vector until it converges to the largest
        // eigenvector, then normalise the cross product with a known axis.
        // For robustness we instead use the analytic eigen-decomposition of a
        // symmetric 3x3 matrix (Jacobi rotations) below.
        float a[3][3] = {{xx, xy, xz}, {xy, yy, yz}, {xz, yz, zz}};
        float v[3][3] = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        for (int sweep = 0; sweep < 8; ++sweep) {
            int pIdx = 0, qIdx = 1;
            float maxVal = std::abs(a[0][1]);
            if (std::abs(a[0][2]) > maxVal) { maxVal = std::abs(a[0][2]); pIdx = 0; qIdx = 2; }
            if (std::abs(a[1][2]) > maxVal) { maxVal = std::abs(a[1][2]); pIdx = 1; qIdx = 2; }
            if (maxVal < 1e-9f) break;
            const float theta = 0.5f * std::atan2(2.f * a[pIdx][qIdx],
                                                  a[qIdx][qIdx] - a[pIdx][pIdx]);
            const float c = std::cos(theta), s = std::sin(theta);
            for (int r = 0; r < 3; ++r) {
                const float arp = a[r][pIdx], arq = a[r][qIdx];
                a[r][pIdx] = c * arp - s * arq;
                a[r][qIdx] = s * arp + c * arq;
            }
            for (int r = 0; r < 3; ++r) {
                const float ap = a[pIdx][r], aq = a[qIdx][r];
                a[pIdx][r] = c * ap - s * aq;
                a[qIdx][r] = s * ap + c * aq;
            }
            for (int r = 0; r < 3; ++r) {
                const float vp = v[r][pIdx], vq = v[r][qIdx];
                v[r][pIdx] = c * vp - s * vq;
                v[r][qIdx] = s * vp + c * vq;
            }
        }
        int minIdx = 0;
        if (a[1][1] < a[minIdx][minIdx]) minIdx = 1;
        if (a[2][2] < a[minIdx][minIdx]) minIdx = 2;
        Vec3 normal(v[0][minIdx], v[1][minIdx], v[2][minIdx]);
        normal = normal.normalized();
        if (normal.lengthSquared() < 0.5f) continue;
        normals[i] = normal;
    }

    orientNormalsToOrigins();
}

void PointCloud::orientNormalsToOrigins() {
    if (normals.size() != positions.size()) return;
    for (size_t i = 0; i < positions.size(); ++i) {
        Vec3 viewDir(0.f, 1.f, 0.f);
        if (i < origins.size()) viewDir = origins[i] - positions[i];
        if (viewDir.lengthSquared() < 1e-8f) continue;
        if (dot(normals[i], viewDir) < 0.f) normals[i] = -normals[i];
    }
}

bool PointCloud::writePly(const std::string& path, bool binary) const {
    std::ofstream out(path, std::ios::binary);
    if (!out) {
        MSCAN_LOG_ERROR(kTag, "cannot open %s for writing", path.c_str());
        return false;
    }

    const bool hasColor = colors.size() == positions.size();
    const bool hasNormal = normals.size() == positions.size();

    out << "ply\n";
    out << (binary ? "format binary_little_endian 1.0\n" : "format ascii 1.0\n");
    out << "comment generated by MonoScan3D\n";
    out << "element vertex " << positions.size() << "\n";
    out << "property float x\nproperty float y\nproperty float z\n";
    if (hasNormal) {
        out << "property float nx\nproperty float ny\nproperty float nz\n";
    }
    if (hasColor) {
        // Vertex colours are stored as float triplets (0..1), the CloudCompare
        // default. Many viewers also accept uchar; see docs for the uchar variant.
        out << "property float red\nproperty float green\nproperty float blue\n";
    }
    out << "element face 0\n";
    out << "property list uchar int vertex_indices\n";
    out << "end_header\n";

    if (binary) {
        for (size_t i = 0; i < positions.size(); ++i) {
            const Vec3& p = positions[i];
            out.write(reinterpret_cast<const char*>(&p.x), sizeof(float));
            out.write(reinterpret_cast<const char*>(&p.y), sizeof(float));
            out.write(reinterpret_cast<const char*>(&p.z), sizeof(float));
            if (hasNormal) {
                const Vec3& n = normals[i];
                out.write(reinterpret_cast<const char*>(&n.x), sizeof(float));
                out.write(reinterpret_cast<const char*>(&n.y), sizeof(float));
                out.write(reinterpret_cast<const char*>(&n.z), sizeof(float));
            }
            if (hasColor) {
                const Vec3& c = colors[i];
                out.write(reinterpret_cast<const char*>(&c.x), sizeof(float));
                out.write(reinterpret_cast<const char*>(&c.y), sizeof(float));
                out.write(reinterpret_cast<const char*>(&c.z), sizeof(float));
            }
        }
    } else {
        for (size_t i = 0; i < positions.size(); ++i) {
            const Vec3& p = positions[i];
            out << p.x << ' ' << p.y << ' ' << p.z;
            if (hasNormal) {
                const Vec3& n = normals[i];
                out << ' ' << n.x << ' ' << n.y << ' ' << n.z;
            }
            if (hasColor) {
                const Vec3& c = colors[i];
                out << ' ' << c.x << ' ' << c.y << ' ' << c.z;
            }
            out << '\n';
        }
    }
    return static_cast<bool>(out);
}

bool PointCloud::readPly(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) return false;
    clear();

    std::string line;
    std::getline(in, line);
    if (line.rfind("ply", 0) != 0) return false;

    bool binary = false;
    size_t vertexCount = 0;
    size_t floatProps = 0;
    bool hasColor = false;
    bool hasNormal = false;
    bool inVertexElement = false;
    bool headerDone = false;

    while (std::getline(in, line)) {
        if (line.rfind("format", 0) == 0) {
            binary = line.find("binary") != std::string::npos;
        } else if (line.rfind("element", 0) == 0) {
            std::istringstream ss(line);
            std::string kw, name;
            size_t count;
            ss >> kw >> name >> count;
            inVertexElement = (name == "vertex");
            if (inVertexElement) vertexCount = count;
        } else if (line.rfind("property", 0) == 0 && inVertexElement) {
            if (line.find("float") != std::string::npos) floatProps++;
            if (line.find("red") != std::string::npos) hasColor = true;
            if (line.find("nx") != std::string::npos) hasNormal = true;
        } else if (line.rfind("end_header", 0) == 0) {
            headerDone = true;
            break;
        }
    }
    if (!headerDone || vertexCount == 0) return false;

    positions.resize(vertexCount);
    if (hasColor) colors.resize(vertexCount);
    if (hasNormal) normals.resize(vertexCount);

    if (binary) {
        std::vector<float> buf(floatProps, 0.f);
        for (size_t i = 0; i < vertexCount; ++i) {
            in.read(reinterpret_cast<char*>(buf.data()),
                    static_cast<std::streamsize>(buf.size() * sizeof(float)));
            if (!in) return false;
            size_t c = 0;
            positions[i] = Vec3(buf[c], buf[c + 1], buf[c + 2]);
            c += 3;
            if (hasNormal) {
                normals[i] = Vec3(buf[c], buf[c + 1], buf[c + 2]);
                c += 3;
            }
            if (hasColor) colors[i] = Vec3(buf[c], buf[c + 1], buf[c + 2]);
        }
    } else {
        for (size_t i = 0; i < vertexCount; ++i) {
            if (!std::getline(in, line)) return false;
            std::istringstream ss(line);
            Vec3 p, n(0.f, 0.f, 1.f), c(1.f);
            ss >> p.x >> p.y >> p.z;
            if (hasNormal) ss >> n.x >> n.y >> n.z;
            if (hasColor) ss >> c.x >> c.y >> c.z;
            positions[i] = p;
            if (hasNormal) normals[i] = n;
            if (hasColor) colors[i] = c;
        }
    }
    return true;
}

}  // namespace mscan
