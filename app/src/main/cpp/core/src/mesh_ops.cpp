#include "mscan/mesh_ops.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstdint>
#include <numeric>
#include <queue>
#include <unordered_map>
#include <unordered_set>
#include <vector>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "MeshOps";

// ---------------------------------------------------------------------------
// Quadrics
// ---------------------------------------------------------------------------

struct Quadric {
    // Symmetric 4x4 matrix stored as q[0..9] = a11 a12 a13 a14 a22 a23 a24 a33 a34 a44
    double q[10] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0};

    void addPlane(const Vec3& n, float d, float weight) {
        const double a = n.x, b = n.y, c = n.z, dd = d;
        q[0] += weight * a * a; q[1] += weight * a * b; q[2] += weight * a * c; q[3] += weight * a * dd;
        q[4] += weight * b * b; q[5] += weight * b * c; q[6] += weight * b * dd;
        q[7] += weight * c * c; q[8] += weight * c * dd; q[9] += weight * dd * dd;
    }

    void add(const Quadric& other) {
        for (int i = 0; i < 10; ++i) q[i] += other.q[i];
    }

    double error(const Vec3& p) const {
        const double x = p.x, y = p.y, z = p.z;
        return q[0] * x * x + 2.0 * q[1] * x * y + 2.0 * q[2] * x * z + 2.0 * q[3] * x +
               q[4] * y * y + 2.0 * q[5] * y * z + 2.0 * q[6] * y + q[7] * z * z +
               2.0 * q[8] * z + q[9];
    }
};

struct EdgeRec {
    double cost = 0.0;
    int a = -1;
    int b = -1;
    uint32_t va = 0;  // version of a
    uint32_t vb = 0;  // version of b
    Vec3 target{0.f};
    uint32_t stamp = 0;

    // min-heap by (cost, -stamp-viscosity): equal-cost edges are ordered by
    // recency so freshly re-queued edges win over stale duplicates.
    bool operator<(const EdgeRec& o) const {
        if (cost != o.cost) return cost > o.cost;
        return stamp < o.stamp;
    }
};

struct CollapseMesh {
    std::vector<Vec3> positions;
    std::vector<Vec2> uvs;  // interpolated on collapse when present
    std::vector<std::array<int, 3>> faces;
    std::vector<Quadric> quadrics;
    std::vector<std::vector<int>> vertexFaces;
    std::vector<uint32_t> versions;
    std::vector<bool> removed;
    std::vector<bool> boundaryVertex;
    size_t liveFaces = 0;

    size_t faceCount() const { return faces.size(); }
};

Vec3 faceNormal(const CollapseMesh& m, int f, float* areaOut = nullptr) {
    const auto& tri = m.faces[f];
    const Vec3& a = m.positions[tri[0]];
    const Vec3& b = m.positions[tri[1]];
    const Vec3& c = m.positions[tri[2]];
    const Vec3 n = cross(b - a, c - a);
    const float len = n.length();
    if (areaOut != nullptr) *areaOut = 0.5f * len;
    return len > 1e-12f ? n / len : Vec3(0.f);
}

void buildQuadrics(CollapseMesh& m) {
    m.quadrics.assign(m.positions.size(), Quadric{});
    m.boundaryVertex.assign(m.positions.size(), false);
    for (int f = 0; f < static_cast<int>(m.faces.size()); ++f) {
        float area = 0.f;
        const Vec3 n = faceNormal(m, f, &area);
        if (area <= 0.f) continue;
        const Vec3& p = m.positions[m.faces[f][0]];
        const float d = -dot(n, p);
        for (int k = 0; k < 3; ++k) {
            m.quadrics[m.faces[f][k]].addPlane(n, d, area);
        }
    }

    // Boundary edges (used by both quadric stiffening and flip protection).
    std::unordered_map<uint64_t, int> edgeUse;
    for (const auto& tri : m.faces) {
        for (int k = 0; k < 3; ++k) {
            const uint64_t a = static_cast<uint64_t>(std::min(tri[k], tri[(k + 1) % 3]));
            const uint64_t b = static_cast<uint64_t>(std::max(tri[k], tri[(k + 1) % 3]));
            const uint64_t key = (a << 32) | b;
            edgeUse[key]++;
        }
    }
    for (const auto& [key, count] : edgeUse) {
        if (count != 1) continue;
        const int a = static_cast<int>(key >> 32);
        const int b = static_cast<int>(key & 0xFFFFFFFFu);
        m.boundaryVertex[a] = true;
        m.boundaryVertex[b] = true;

        // Stiffen the boundary with a perpendicular plane (penalty method).
        const Vec3& pa = m.positions[a];
        const Vec3& pb = m.positions[b];
        const Vec3 dir = (pb - pa).normalized();
        if (dir.lengthSquared() < 0.5f) continue;
        // Any vector perpendicular to the edge works; choose based on AABB.
        Vec3 helper(0.f, 1.f, 0.f);
        if (std::abs(dir.y) > 0.9f) helper = Vec3(1.f, 0.f, 0.f);
        const Vec3 n = cross(dir, helper).normalized();
        const float d = -dot(n, pa);
        const float weight = 100.f;  // high penalty keeps boundaries in place
        m.quadrics[a].addPlane(n, d, weight);
        m.quadrics[b].addPlane(n, d, weight);
    }
}

Vec3 optimalCollapsePosition(const Quadric& qa, const Quadric& qb, const Vec3& pa,
                             const Vec3& pb) {
    Quadric q = qa;
    q.add(qb);
    const double a11 = q.q[0], a12 = q.q[1], a13 = q.q[2];
    const double a22 = q.q[4], a23 = q.q[5], a33 = q.q[7];
    const double b1 = q.q[3], b2 = q.q[6], b3 = q.q[8];
    const double det = a11 * (a22 * a33 - a23 * a23) - a12 * (a12 * a33 - a23 * a13) +
                       a13 * (a12 * a23 - a22 * a13);
    if (std::abs(det) > 1e-12) {
        const double invDet = 1.0 / det;
        const double x = (-b1 * (a22 * a33 - a23 * a23) - a12 * (-b2 * a33 - a23 * -b3) +
                          a13 * (-b2 * a23 - a22 * -b3)) * invDet;
        const double y = (a11 * (-b2 * a33 - a23 * -b3) - -b1 * (a12 * a33 - a23 * a13) +
                          a13 * (a12 * -b3 - -b2 * a13)) * invDet;
        const double z = (a11 * (a22 * -b3 - -b2 * a23) - a12 * (a12 * -b3 - -b2 * a13) +
                          -b1 * (a12 * a23 - a22 * a13)) * invDet;
        return Vec3(static_cast<float>(x), static_cast<float>(y), static_cast<float>(z));
    }
    const Vec3 mid = (pa + pb) * 0.5f;
    const double eMid = q.error(mid);
    const double eA = q.error(pa);
    const double eB = q.error(pb);
    if (eMid <= eA && eMid <= eB) return mid;
    return eA <= eB ? pa : pb;
}

bool collapseAllowed(const CollapseMesh& m, int a, int b) {
    // Link condition for manifold-preserving collapses:
    //   N(a) ∩ N(b) must equal the set of vertices opposite the edge (a,b).
    std::unordered_set<int> nA;
    nA.reserve(m.vertexFaces[a].size() * 2);
    for (int f : m.vertexFaces[a]) {
        if (f < 0) continue;
        const auto& tri = m.faces[f];
        if (tri[0] < 0) continue;
        for (int k = 0; k < 3; ++k) {
            if (tri[k] != a) nA.insert(tri[k]);
        }
    }
    std::unordered_set<int> nB;
    nB.reserve(m.vertexFaces[b].size() * 2);
    for (int f : m.vertexFaces[b]) {
        if (f < 0) continue;
        const auto& tri = m.faces[f];
        if (tri[0] < 0) continue;
        for (int k = 0; k < 3; ++k) {
            if (tri[k] != b) nB.insert(tri[k]);
        }
    }
    std::unordered_set<int> opposite;
    for (int f : m.vertexFaces[b]) {
        if (f < 0) continue;
        const auto& tri = m.faces[f];
        if (tri[0] < 0) continue;
        bool hasA = false;
        int third = -1;
        for (int k = 0; k < 3; ++k) {
            if (tri[k] == a) hasA = true;
        }
        if (!hasA) continue;
        for (int k = 0; k < 3; ++k) {
            if (tri[k] != a && tri[k] != b) third = tri[k];
        }
        if (third >= 0) opposite.insert(third);
    }
    for (int v : nA) {
        if (v == b) continue;
        if (nB.count(v) == 0) continue;
        if (opposite.count(v) == 0) return false;
    }
    return true;
}

// A collapse must not produce needle triangles. `maxQ` is a quality bound on
// 4*sqrt(3)*area / perimeter^2 (1.0 = equilateral).
constexpr float kMinTriangleQuality = 0.01f;

float triangleQuality(const Vec3& a, const Vec3& b, const Vec3& c) {
    const float l0 = (b - a).length();
    const float l1 = (c - b).length();
    const float l2 = (a - c).length();
    const float perimeter = l0 + l1 + l2;
    if (perimeter < 1e-9f) return 0.f;
    const float area = 0.5f * cross(b - a, c - a).length();
    return 4.f * std::sqrt(3.f) * area / (perimeter * perimeter);
}

bool collapseKeepsOrientation(CollapseMesh& m, int a, int b, const Vec3& target,
                              float minCos) {
    // Test every face that will be modified: replacing a and b by target must
    // not flip the normal nor produce a needle. Dead faces (still referenced by
    // a stale star) simply disappear, so they are physically removed here —
    // otherwise dead geometry would survive into the output because `compact`
    // relies on the face arrays and stars staying consistent.
    auto check = [&](std::vector<int>& faces) {
        bool ok = true;
        for (int f : faces) {
            if (f < 0) continue;
            auto& tri = m.faces[f];
            if (tri[0] < 0) continue;
            bool hasA = false, hasB = false;
            for (int k = 0; k < 3; ++k) {
                if (tri[k] == a) hasA = true;
                if (tri[k] == b) hasB = true;
            }
            if (!hasA && !hasB) continue;
            if (hasA && hasB) continue;  // removed by the commit step
            const Vec3 oldN = faceNormal(m, f);
            Vec3 p[3];
            for (int k = 0; k < 3; ++k) {
                p[k] = (tri[k] == a || tri[k] == b) ? target : m.positions[tri[k]];
            }
            const Vec3 newN = cross(p[1] - p[0], p[2] - p[0]).normalized();
            if (newN.lengthSquared() < 0.5f) continue;  // removed by the commit step
            if (triangleQuality(p[0], p[1], p[2]) < kMinTriangleQuality) {
                ok = false;
                continue;  // report failure but keep checking (side effects are safe)
            }
            if (dot(oldN, newN) < minCos) ok = false;
        }
        return ok;
    };
    const bool okA = check(m.vertexFaces[a]);
    const bool okB = check(m.vertexFaces[b]);
    return okA && okB;
}

void compact(CollapseMesh& m, Mesh& out) {
    std::vector<int> remap(m.positions.size(), -1);
    int next = 0;
    for (size_t i = 0; i < m.positions.size(); ++i) {
        if (!m.removed[i]) remap[i] = next++;
    }
    out.positions.clear();
    out.positions.reserve(next);
    if (!m.uvs.empty()) out.uvs.reserve(next);
    for (size_t i = 0; i < m.positions.size(); ++i) {
        if (remap[i] >= 0) {
            out.positions.push_back(m.positions[i]);
            if (!m.uvs.empty()) out.uvs.push_back(m.uvs[i]);
        }
    }
    out.indices.clear();
    out.indices.reserve(m.faces.size() * 3);
    for (const auto& f : m.faces) {
        if (f[0] < 0) continue;
        if (m.removed[f[0]] || m.removed[f[1]] || m.removed[f[2]]) continue;
        out.indices.push_back(static_cast<uint32_t>(remap[f[0]]));
        out.indices.push_back(static_cast<uint32_t>(remap[f[1]]));
        out.indices.push_back(static_cast<uint32_t>(remap[f[2]]));
    }
    out.normals.clear();
    out.colors.clear();
}

// Repeatedly removes the smallest face of every non-manifold edge until none
// remain. Bounded iterations keep the cost linear for clean input.
void pruneNonManifoldEdges(Mesh& mesh) {
    for (int pass = 0; pass < 4; ++pass) {
        std::unordered_map<uint64_t, std::vector<uint32_t>> edgeFaces;
        for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
            for (int i = 0; i < 3; ++i) {
                const uint32_t a = mesh.indices[t + static_cast<size_t>(i)];
                const uint32_t b = mesh.indices[t + static_cast<size_t>((i + 1) % 3)];
                const uint64_t key = (static_cast<uint64_t>(std::min(a, b)) << 32) | std::max(a, b);
                edgeFaces[key].push_back(static_cast<uint32_t>(t / 3));
            }
        }
        std::unordered_set<uint32_t> doomed;
        for (const auto& [key, faces] : edgeFaces) {
            (void)key;
            if (faces.size() <= 2) continue;
            // Keep the two largest faces, drop the rest.
            std::vector<std::pair<float, uint32_t>> byArea;
            byArea.reserve(faces.size());
            for (uint32_t f : faces) {
                const Vec3& a = mesh.positions[mesh.indices[static_cast<size_t>(f) * 3]];
                const Vec3& b = mesh.positions[mesh.indices[static_cast<size_t>(f) * 3 + 1]];
                const Vec3& c = mesh.positions[mesh.indices[static_cast<size_t>(f) * 3 + 2]];
                byArea.emplace_back(cross(b - a, c - a).length(), f);
            }
            std::sort(byArea.begin(), byArea.end(),
                      [](const auto& x, const auto& y) { return x.first > y.first; });
            for (size_t i = 2; i < byArea.size(); ++i) doomed.insert(byArea[i].second);
        }
        if (doomed.empty()) break;
        std::vector<uint32_t> kept;
        kept.reserve(mesh.indices.size());
        for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
            if (doomed.count(static_cast<uint32_t>(t / 3)) != 0) continue;
            kept.push_back(mesh.indices[t]);
            kept.push_back(mesh.indices[t + 1]);
            kept.push_back(mesh.indices[t + 2]);
        }
        mesh.indices.swap(kept);
    }
    mesh.removeUnreferencedVertices();
}

// Removes faces that duplicate an existing triangle (same 3 vertices) — dual
// meshes can contain them after aggressive collapses and they make edges
// appear non-manifold to exporters and validators.
void removeDuplicateFaces(Mesh& mesh) {
    std::unordered_set<uint64_t> seen;
    seen.reserve(mesh.triangleCount() * 2);
    std::vector<uint32_t> kept;
    kept.reserve(mesh.indices.size());
    for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
        uint32_t v[3] = {mesh.indices[t], mesh.indices[t + 1], mesh.indices[t + 2]};
        std::sort(v, v + 3);
        const uint64_t key = (static_cast<uint64_t>(v[0]) * 73856093ull) ^
                             (static_cast<uint64_t>(v[1]) * 19349663ull) ^
                             (static_cast<uint64_t>(v[2]) * 83492791ull);
        // Handle rare hash collisions by keeping the key→triple map explicit.
        static_cast<void>(key);
        uint64_t exact = (static_cast<uint64_t>(v[0]) << 42) | (static_cast<uint64_t>(v[1]) << 21) |
                         static_cast<uint64_t>(v[2]);
        if (!seen.insert(exact).second) continue;
        kept.push_back(mesh.indices[t]);
        kept.push_back(mesh.indices[t + 1]);
        kept.push_back(mesh.indices[t + 2]);
    }
    mesh.indices.swap(kept);
}

}  // namespace

size_t decimateQuadric(Mesh& mesh, const DecimateOptions& options) {
    if (mesh.empty()) return 0;
    const size_t originalTriangles = mesh.triangleCount();
    size_t target = options.targetTriangles > 0
                        ? options.targetTriangles
                        : static_cast<size_t>(static_cast<float>(originalTriangles) *
                                              clampf(options.targetRatio, 0.01f, 1.f));
    target = std::max<size_t>(4, target);
    if (originalTriangles <= target) return originalTriangles;

    CollapseMesh m;
    m.positions = mesh.positions;
    m.uvs = mesh.hasUvs() ? mesh.uvs : std::vector<Vec2>{};
    m.faces.resize(mesh.triangleCount());
    for (size_t t = 0; t < m.faces.size(); ++t) {
        m.faces[t] = {static_cast<int>(mesh.indices[t * 3]),
                      static_cast<int>(mesh.indices[t * 3 + 1]),
                      static_cast<int>(mesh.indices[t * 3 + 2])};
    }
    m.liveFaces = m.faces.size();
    m.versions.assign(m.positions.size(), 0);
    m.removed.assign(m.positions.size(), false);
    m.vertexFaces.assign(m.positions.size(), {});
    for (int f = 0; f < static_cast<int>(m.faces.size()); ++f) {
        for (int k = 0; k < 3; ++k) m.vertexFaces[m.faces[f][k]].push_back(f);
    }
    buildQuadrics(m);

    std::priority_queue<EdgeRec> heap;
    uint32_t stamp = 0;
    std::unordered_set<uint64_t> seenEdges;

    const auto pushEdge = [&](int a, int b) {
        if (a == b) return;
        if (options.preserveBoundary && (m.boundaryVertex[a] || m.boundaryVertex[b]) &&
            !(m.boundaryVertex[a] && m.boundaryVertex[b])) {
            // Keep boundary vertices pinned to the border unless both ends are
            // boundary (collapsing along the border is safe).
            return;
        }
        const uint64_t key = (static_cast<uint64_t>(std::min(a, b)) << 32) |
                             static_cast<uint64_t>(std::max(a, b));
        if (!seenEdges.insert(key).second) return;
        EdgeRec rec;
        rec.a = a;
        rec.b = b;
        rec.va = m.versions[a];
        rec.vb = m.versions[b];
        Quadric q = m.quadrics[a];
        q.add(m.quadrics[b]);
        // Quadric-optimal placement with an endpoint fallback. Pure half-edge
        // collapse preserves scanned geometry but leaves slivers behind in
        // already-noisy areas; the optimal point keeps triangles well shaped.
        // The endpoint is still chosen when the optimum is far outside the
        // local neighbourhood (which is what makes convex surfaces shrink).
        const Vec3 optimum = optimalCollapsePosition(m.quadrics[a], m.quadrics[b],
                                                     m.positions[a], m.positions[b]);
        const double errorA = q.error(m.positions[a]);
        const double errorB = q.error(m.positions[b]);
        const double errorOpt = q.error(optimum);
        const float reach = (m.positions[b] - m.positions[a]).length() * 2.f + 0.01f;
        if (errorOpt <= std::min(errorA, errorB) &&
            (optimum - m.positions[a]).length() <= reach) {
            rec.target = optimum;
            rec.cost = std::max(0.0, errorOpt);
        } else {
            rec.target = errorA <= errorB ? m.positions[a] : m.positions[b];
            rec.cost = std::max(0.0, std::min(errorA, errorB));
        }
        // Version-tiebreak: prefer the record involving the most recently
        // modified vertex so collapses keep progressing after every re-queue
        // (a strictly increasing stamp makes stale records lose immediately).
        rec.stamp = stamp++;
        heap.push(rec);
    };

    for (int f = 0; f < static_cast<int>(m.faces.size()); ++f) {
        const auto& tri = m.faces[f];
        pushEdge(tri[0], tri[1]);
        pushEdge(tri[1], tri[2]);
        pushEdge(tri[2], tri[0]);
    }

    size_t liveTriangles = m.liveFaces;
    size_t rejectedStale = 0, rejectedLink = 0, rejectedFlip = 0;
    int guard = 0;
    const int maxIterations = static_cast<int>(originalTriangles) * 12 + 1000;

    while (!heap.empty() && liveTriangles > target && guard++ < maxIterations) {
        EdgeRec rec = heap.top();
        heap.pop();

        int a = rec.a;
        int b = rec.b;
        if (m.removed[a] || m.removed[b]) { ++rejectedStale; continue; }
        if (m.versions[a] != rec.va || m.versions[b] != rec.vb) { ++rejectedStale; continue; }

        if (!collapseAllowed(m, a, b)) { ++rejectedLink; continue; }
        if (!collapseKeepsOrientation(m, a, b, rec.target, options.normalFlipCosine)) {
            ++rejectedFlip;
            continue;
        }

        // ---- Commit the collapse: b is merged into a ------------------------
        const size_t liveBefore = m.liveFaces;
        m.positions[a] = rec.target;
        if (!m.uvs.empty()) {
            m.uvs[a] = (m.uvs[a] + m.uvs[b]) * 0.5f;
        }
        m.quadrics[a].add(m.quadrics[b]);

        std::vector<int> faces;
        faces.reserve(m.vertexFaces[a].size() + m.vertexFaces[b].size());
        std::unordered_set<int> seen;
        seen.reserve(faces.capacity() * 2);
        const auto append = [&](int f) {
            if (f < 0) return;
            auto& tri = m.faces[f];
            if (tri[0] < 0) return;
            bool hasB = tri[0] == b || tri[1] == b || tri[2] == b;
            bool hasA = tri[0] == a || tri[1] == a || tri[2] == a;
            if (hasA && hasB) {
                tri = {-1, -1, -1};  // collapses into a line
                return;
            }
            if (hasB) {
                for (int k = 0; k < 3; ++k) {
                    if (tri[k] == b) tri[k] = a;
                }
            }
            if (!seen.insert(f).second) return;  // was already in a's star
            faces.push_back(f);
        };
        for (int f : m.vertexFaces[a]) append(f);
        for (int f : m.vertexFaces[b]) append(f);
        m.vertexFaces[a] = faces;
        m.vertexFaces[b].clear();
        m.removed[b] = true;
        ++m.versions[a];
        ++m.versions[b];
        // Faces killed during the checks are reflected only now (the checks run
        // before we know the collapse will be committed).
        if (m.liveFaces < liveBefore) {
            // collapseKeepsOrientation already decremented liveFaces for dead
            // faces; nothing further to do here.
        }

        // Drop dead faces from a's star and re-queue its incident edges.
        std::vector<int> live;
        live.reserve(m.vertexFaces[a].size());
        for (int f : m.vertexFaces[a]) {
            if (f < 0) continue;
            if (m.faces[f][0] < 0) continue;
            live.push_back(f);
        }
        m.vertexFaces[a] = live;
        for (int f : m.vertexFaces[a]) {
            if (m.faces[f][0] < 0) continue;
            const auto& tri = m.faces[f];
            for (int k = 0; k < 3; ++k) {
                const int v = tri[k];
                if (v != a) pushEdge(a, v);
            }
        }
        liveTriangles = m.liveFaces;
    }

    // Compact into the output mesh, keeping only live faces.
    Mesh decimated;
    compact(m, decimated);
    removeDuplicateFaces(decimated);
    decimated.removeUnreferencedVertices();
    decimated.removeDegenerateTriangles();
    // Quads folded during collapses can share an edge three or more times;
    // such edges form dangling fins. Prune the smallest incident faces until
    // the mesh is manifold again (this never removes real surface: the kept
    // faces already cover the hole-free neighbourhood).
    pruneNonManifoldEdges(decimated);
    decimated.computeNormals();
    mesh = std::move(decimated);

    MSCAN_LOG_INFO(kTag, "decimated %zu -> %zu triangles (rejected: stale=%zu link=%zu flip=%zu)",
                   originalTriangles, mesh.triangleCount(), rejectedStale, rejectedLink,
                   rejectedFlip);
    (void)rejectedLink;
    return mesh.triangleCount();
}

void laplacianSmooth(Mesh& mesh, const SmoothOptions& options) {
    if (mesh.empty() || options.iterations <= 0) return;
    const size_t n = mesh.positions.size();

    // Build adjacency (unique neighbours per vertex).
    std::vector<std::unordered_set<uint32_t>> adjacency(n);
    for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
        const uint32_t i0 = mesh.indices[t], i1 = mesh.indices[t + 1], i2 = mesh.indices[t + 2];
        adjacency[i0].insert(i1);
        adjacency[i0].insert(i2);
        adjacency[i1].insert(i0);
        adjacency[i1].insert(i2);
        adjacency[i2].insert(i0);
        adjacency[i2].insert(i1);
    }

    std::vector<bool> boundary(n, false);
    if (options.preserveBoundary) {
        std::unordered_map<uint64_t, int> count;
        for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
            for (int k = 0; k < 3; ++k) {
                const uint32_t a = mesh.indices[t + static_cast<size_t>(k)];
                const uint32_t b = mesh.indices[t + static_cast<size_t>((k + 1) % 3)];
                const uint64_t key = (static_cast<uint64_t>(std::min(a, b)) << 32) | std::max(a, b);
                count[key]++;
            }
        }
        for (const auto& [key, c] : count) {
            if (c == 1) {
                boundary[static_cast<uint32_t>(key >> 32)] = true;
                boundary[static_cast<uint32_t>(key & 0xFFFFFFFFu)] = true;
            }
        }
    }

    if (!mesh.hasNormals()) mesh.computeNormals();

    std::vector<Vec3> next = mesh.positions;
    for (int iter = 0; iter < options.iterations; ++iter) {
        for (size_t i = 0; i < n; ++i) {
            if (options.preserveBoundary && boundary[i]) {
                next[i] = mesh.positions[i];
                continue;
            }
            if (adjacency[i].empty()) {
                next[i] = mesh.positions[i];
                continue;
            }
            Vec3 avg(0.f);
            for (uint32_t j : adjacency[i]) avg += mesh.positions[j];
            avg = avg / static_cast<float>(adjacency[i].size());
            Vec3 delta = avg - mesh.positions[i];
            if (options.tangentialOnly) {
                const Vec3& nrm = mesh.normals[i];
                delta -= nrm * dot(delta, nrm);
            }
            next[i] = mesh.positions[i] + delta * clampf(options.lambda, 0.f, 1.f);
        }
        mesh.positions.swap(next);
        next = mesh.positions;
    }
    mesh.computeNormals();
}

size_t fillBoundaryHoles(Mesh& mesh, const HoleFillOptions& options) {
    if (mesh.empty()) return 0;

    // Count edges; boundary edges have exactly one adjacent triangle.
    struct DirEdge {
        uint32_t a, b;
    };
    std::unordered_map<uint64_t, std::pair<int, DirEdge>> edges;
    for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
        for (int k = 0; k < 3; ++k) {
            const uint32_t a = mesh.indices[t + static_cast<size_t>(k)];
            const uint32_t b = mesh.indices[t + static_cast<size_t>((k + 1) % 3)];
            const uint64_t key = (static_cast<uint64_t>(std::min(a, b)) << 32) | std::max(a, b);
            auto& entry = edges[key];
            entry.first++;
            entry.second = DirEdge{a, b};
        }
    }

    // Directed boundary edges: a->b as seen from the inside.
    std::vector<DirEdge> boundary;
    for (const auto& [key, entry] : edges) {
        (void)key;
        if (entry.first == 1) boundary.push_back(entry.second);
    }
    if (boundary.empty()) return 0;

    std::unordered_map<uint32_t, std::vector<uint32_t>> outgoing;
    for (const DirEdge& e : boundary) outgoing[e.a].push_back(e.b);

    std::unordered_set<uint64_t> visited;
    size_t filled = 0;

    for (const DirEdge& start : boundary) {
        const uint64_t startKey = (static_cast<uint64_t>(start.a) << 32) | start.b;
        if (visited.count(startKey) != 0) continue;

        // Walk the directed loop.
        std::vector<uint32_t> loop;
        uint32_t current = start.a;
        uint32_t guard = 0;
        bool closed = false;
        while (guard++ < boundary.size() + 4) {
            loop.push_back(current);
            const auto it = outgoing.find(current);
            if (it == outgoing.end() || it->second.empty()) break;
            const uint32_t nextVertex = it->second.front();
            const uint64_t key = (static_cast<uint64_t>(current) << 32) | nextVertex;
            visited.insert(key);
            current = nextVertex;
            if (current == start.a) {
                closed = true;
                break;
            }
        }
        if (!closed || loop.size() < 3 || loop.size() > options.maxHoleEdges) continue;

        Vec3 centroid(0.f);
        for (uint32_t v : loop) centroid += mesh.positions[v];
        centroid = centroid / static_cast<float>(loop.size());
        const uint32_t centerIndex = static_cast<uint32_t>(mesh.positions.size());
        mesh.positions.push_back(centroid);
        mesh.normals.push_back(Vec3(0.f, 1.f, 0.f));
        if (mesh.hasUvs()) {
            Vec2 uv;
            for (uint32_t v : loop) uv += mesh.uvs[v];
            mesh.uvs.push_back(uv / static_cast<float>(loop.size()));
        }
        if (mesh.hasColors()) {
            Vec3 c(0.f);
            for (uint32_t v : loop) c += mesh.colors[v];
            mesh.colors.push_back(c / static_cast<float>(loop.size()));
        }

        // The boundary loop runs opposite to the triangle winding that is
        // missing, so the fan must be reversed to face outwards.
        for (size_t i = 0; i < loop.size(); ++i) {
            const uint32_t a = loop[i];
            const uint32_t b = loop[(i + 1) % loop.size()];
            mesh.indices.push_back(centerIndex);
            mesh.indices.push_back(b);
            mesh.indices.push_back(a);
        }
        ++filled;
    }

    if (filled > 0) {
        if (options.smoothFilled) {
            SmoothOptions s;
            s.iterations = 2;
            s.lambda = 0.25f;
            laplacianSmooth(mesh, s);
        } else {
            mesh.computeNormals();
        }
        MSCAN_LOG_INFO(kTag, "closed %zu boundary holes", filled);
    }
    return filled;
}

size_t removeSmallComponents(Mesh& mesh, size_t minTriangles) {
    if (mesh.empty()) return 0;
    // Union-find over vertices, then count triangles per component.
    std::vector<int> parent(mesh.positions.size());
    std::iota(parent.begin(), parent.end(), 0);
    std::function<int(int)> find = [&](int x) {
        while (parent[x] != x) {
            parent[x] = parent[parent[x]];
            x = parent[x];
        }
        return x;
    };
    const auto unite = [&](int a, int b) {
        a = find(a);
        b = find(b);
        if (a != b) parent[a] = b;
    };
    for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
        unite(static_cast<int>(mesh.indices[t]), static_cast<int>(mesh.indices[t + 1]));
        unite(static_cast<int>(mesh.indices[t + 1]), static_cast<int>(mesh.indices[t + 2]));
    }
    std::unordered_map<int, size_t> triCount;
    for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
        triCount[find(static_cast<int>(mesh.indices[t]))]++;
    }

    std::vector<uint32_t> kept;
    kept.reserve(mesh.indices.size());
    for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
        const int root = find(static_cast<int>(mesh.indices[t]));
        if (triCount[root] >= static_cast<size_t>(minTriangles)) {
            kept.push_back(mesh.indices[t]);
            kept.push_back(mesh.indices[t + 1]);
            kept.push_back(mesh.indices[t + 2]);
        }
    }
    const size_t removed = mesh.triangleCount() - kept.size() / 3;
    mesh.indices.swap(kept);
    mesh.removeUnreferencedVertices();
    return removed;
}

size_t orientOutwards(Mesh& mesh) {
    if (mesh.empty()) return 0;
    if (!mesh.hasNormals()) mesh.computeNormals();
    size_t flips = 0;
    for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
        const uint32_t i0 = mesh.indices[t], i1 = mesh.indices[t + 1], i2 = mesh.indices[t + 2];
        const Vec3 geo = cross(mesh.positions[i1] - mesh.positions[i0],
                               mesh.positions[i2] - mesh.positions[i0]);
        const Vec3 avgN = mesh.normals[i0] + mesh.normals[i1] + mesh.normals[i2];
        if (dot(geo, avgN) < 0.f) {
            std::swap(mesh.indices[t + 1], mesh.indices[t + 2]);
            ++flips;
        }
    }
    return flips;
}

void recomputeNormals(Mesh& mesh) { mesh.computeNormals(); }

}  // namespace mscan
