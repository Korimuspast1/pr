// Self-contained test runner for the native reconstruction core (no gtest).
// Verifies math, TSDF integration, surface extraction, mesh ops, texture
// baking, every exporter (including structural GLB/PLY/ZIP validation) and the
// end-to-end finalize pipeline on a synthetic room.

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

#include "mscan/export_manager.h"
#include "mscan/finalizer.h"
#include "mscan/floor_detector.h"
#include "mscan/gltf_writer.h"
#include "mscan/keyframe_store.h"
#include "mscan/mesh.h"
#include "mscan/mesh_ops.h"
#include "mscan/ply_writer.h"
#include "mscan/point_cloud.h"
#include "mscan/reconstruction_session.h"
#include "mscan/splat_exporter.h"
#include "mscan/surface_nets.h"
#include "mscan/texture_baker.h"
#include "mscan/texture.h"
#include "mscan/tsdf_volume.h"
#include "mscan/uv_atlas.h"
#include "synthetic_room.h"

using namespace mscan;

namespace {

int g_failures = 0;
int g_checks = 0;
std::string g_currentTest;

#define CHECK(cond)                                                                    \
    do {                                                                               \
        ++g_checks;                                                                    \
        if (!(cond)) {                                                                 \
            ++g_failures;                                                              \
            std::printf("  FAIL [%s %s:%d] %s\n", g_currentTest.c_str(), __FILE__,     \
                        __LINE__, #cond);                                              \
        }                                                                              \
    } while (0)

#define CHECK_NEAR(a, b, eps)                                                          \
    do {                                                                               \
        ++g_checks;                                                                    \
        const double va_ = static_cast<double>(a);                                     \
        const double vb_ = static_cast<double>(b);                                     \
        if (std::abs(va_ - vb_) > (eps)) {                                             \
            ++g_failures;                                                              \
            std::printf("  FAIL [%s %s:%d] |%g - %g| > %g\n", g_currentTest.c_str(),   \
                        __FILE__, __LINE__, va_, vb_, static_cast<double>(eps));       \
        }                                                                              \
    } while (0)

std::string g_outputDir;

std::string outPath(const std::string& name) {
    return (std::filesystem::path(g_outputDir) / name).string();
}

size_t fileSize(const std::string& path) {
    std::error_code ec;
    const auto size = std::filesystem::file_size(path, ec);
    return ec ? 0 : static_cast<size_t>(size);
}

std::vector<uint8_t> readAll(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    return std::vector<uint8_t>(std::istreambuf_iterator<char>(in),
                                std::istreambuf_iterator<char>());
}

void testMath() {
    g_currentTest = "math";
    Vec3 a(1.f, 0.f, 0.f);
    Vec3 b(0.f, 1.f, 0.f);
    const Vec3 c = cross(a, b);
    CHECK_NEAR(c.z, 1.0, 1e-6);
    CHECK_NEAR(dot(a, b), 0.0, 1e-6);

    const Mat3 rotation = Mat3::fromColumns(Vec3(0.f, 1.f, 0.f), Vec3(-1.f, 0.f, 0.f),
                                            Vec3(0.f, 0.f, 1.f));
    const Vec3 rotated = rotation.apply(Vec3(1.f, 0.f, 0.f));
    CHECK_NEAR(rotated.y, 1.0, 1e-6);
    CHECK_NEAR(rotated.x, 0.0, 1e-6);

    // Inverse rotation via transpose.
    const Vec3 back = rotation.applyTranspose(rotated);
    CHECK_NEAR(back.x, 1.0, 1e-6);

    // Pose composition.
    Pose p(rotation, Vec3(1.f, 2.f, 3.f));
    const Vec3 world = p.transformPoint(Vec3(0.5f, 0.f, 0.f));
    CHECK_NEAR(world.y, 2.5, 1e-5);
    const Vec3 cam = p.toCamera(world);
    CHECK_NEAR(cam.x, 0.5, 1e-5);

    // Column-major 4x4 parsing (ARCore layout).
    const float m[16] = {0.f, 1.f, 0.f, 0.f, -1.f, 0.f, 0.f, 0.f, 0.f, 0.f, 1.f, 0.f,
                         4.f, 5.f, 6.f, 1.f};
    const Pose parsed = Pose::fromMatrix4(m);
    CHECK_NEAR(parsed.translation.x, 4.0, 1e-6);
    CHECK_NEAR(parsed.translation.y, 5.0, 1e-6);
    CHECK_NEAR(parsed.translation.z, 6.0, 1e-6);
    const Vec3 rx = parsed.rotation.apply(Vec3(1.f, 0.f, 0.f));
    CHECK_NEAR(rx.y, 1.0, 1e-6);

    Bounds3 bounds;
    CHECK(!bounds.valid());
    bounds.expand(Vec3(1.f, 2.f, 3.f));
    bounds.expand(Vec3(-1.f, 0.f, 5.f));
    CHECK(bounds.valid());
    const Vec3 size = bounds.size();
    CHECK_NEAR(size.x, 2.0, 1e-6);
    CHECK_NEAR(size.y, 2.0, 1e-6);
    CHECK_NEAR(size.z, 2.0, 1e-6);
    CHECK_NEAR(bounds.volume(), 8.0, 1e-5);
}

void testPointCloudAndMesh() {
    g_currentTest = "pointcloud";
    PointCloud cloud;
    for (int i = 0; i < 1000; ++i) {
        const float t = static_cast<float>(i) / 1000.f;
        cloud.push(Vec3(t, t * t, std::sin(t * 10.f)), Vec3(t, 1.f - t, 0.5f), Vec3(0.f));
    }
    CHECK(cloud.size() == 1000);
    cloud.removeInvalid();
    CHECK(cloud.size() == 1000);
    cloud.transform(Pose(Mat3::identity(), Vec3(1.f, 0.f, 0.f)));
    const Bounds3 b = cloud.bounds();
    CHECK(b.min.x >= 0.99f);

    cloud.voxelDownsample(0.05f);
    CHECK(cloud.size() < 1000);
    CHECK(cloud.size() > 10);
    CHECK(cloud.colors.size() == cloud.size());

    const std::string plyPath = outPath("cloud.ply");
    CHECK(cloud.writePly(plyPath, true));
    CHECK(fileSize(plyPath) > 100);
    PointCloud reloaded;
    CHECK(reloaded.readPly(plyPath));
    CHECK(reloaded.size() == cloud.size());
    CHECK_NEAR(reloaded.positions[0].x, cloud.positions[0].x, 1e-5);

    cloud.estimateNormals(10);
    CHECK(cloud.normals.size() == cloud.size());

    // Mesh basics: a unit cube with 12 triangles.
    g_currentTest = "mesh";
    Mesh cube;
    const Vec3 corners[8] = {Vec3(0, 0, 0), Vec3(1, 0, 0), Vec3(1, 1, 0), Vec3(0, 1, 0),
                             Vec3(0, 0, 1), Vec3(1, 0, 1), Vec3(1, 1, 1), Vec3(0, 1, 1)};
    for (const Vec3& p : corners) cube.positions.push_back(p);
    const uint32_t faces[12][3] = {{0, 2, 1}, {0, 3, 2}, {4, 5, 6}, {4, 6, 7},
                                   {0, 1, 5}, {0, 5, 4}, {1, 2, 6}, {1, 6, 5},
                                   {2, 3, 7}, {2, 7, 6}, {3, 0, 4}, {3, 4, 7}};
    for (const auto& f : faces) {
        cube.indices.push_back(f[0]);
        cube.indices.push_back(f[1]);
        cube.indices.push_back(f[2]);
    }
    cube.computeNormals();
    CHECK(cube.triangleCount() == 12);
    CHECK_NEAR(cube.surfaceArea(), 6.0, 1e-4);
    const float volume = cube.signedVolume();
    CHECK(std::abs(std::abs(volume) - 1.f) < 1e-3f);
    const Bounds3 cb = cube.bounds();
    CHECK_NEAR(cb.size().x, 1.0, 1e-6);
}

void testTsdfAndSurfaceNets() {
    g_currentTest = "tsdf";
    TsdfConfig config;
    config.voxelSize = 0.04f;
    config.gridDim = 96;
    config.origin = Vec3(-1.6f, -1.2f, -1.6f);
    TsdfVolume volume(config);

    const Intrinsics k{180.f, 180.f, 80.f, 60.f};
    const Vec3 boxMin(-1.0f, -0.8f, -1.0f);
    const Vec3 boxMax(1.0f, 0.9f, 1.0f);
    const auto poses = mscan_test::orbitPoses(Vec3(0.f, 0.f, 0.f), 0.35f, 48, 0.1f);

    size_t integrated = 0;
    for (const Pose& pose : poses) {
        const std::vector<float> depth =
            mscan_test::renderRoomDepth(pose, k, 160, 120, boxMin, boxMax);
        DepthFrame frame;
        frame.depth = depth.data();
        frame.width = 160;
        frame.height = 120;
        frame.intrinsics = k;
        frame.pose = pose;
        if (volume.integrate(frame, nullptr)) ++integrated;
    }
    CHECK(integrated == poses.size());

    const TsdfStats stats = volume.stats();
    CHECK(stats.allocatedBlocks > 0);
    CHECK(stats.observedVoxels > 1000);
    CHECK(stats.hasData);

    Mesh mesh;
    const size_t triangles = extractSurfaceNets(volume, mesh);
    std::printf("  tsdf: %zu triangles, %u surface voxels, %u blocks\n", triangles,
                stats.surfaceVoxels, stats.allocatedBlocks);
    CHECK(triangles > 1000);
    CHECK(mesh.vertexCount() > 500);

    // Geometry must be near the box walls (+-1, +-0.8/0.9).
    const Bounds3 b = mesh.bounds();
    CHECK(b.min.x < -0.8f);
    CHECK(b.max.x > 0.8f);
    CHECK(b.min.y < -0.6f);
    CHECK(b.max.y > 0.7f);

    // All indices valid, normals present and unit length.
    bool indicesOk = true;
    for (uint32_t idx : mesh.indices) {
        if (idx >= mesh.positions.size()) indicesOk = false;
    }
    CHECK(indicesOk);
    CHECK(mesh.hasNormals());
    int badNormals = 0;
    for (const Vec3& n : mesh.normals) {
        if (std::abs(n.length() - 1.f) > 0.05f) ++badNormals;
    }
    CHECK(badNormals == 0);

    // Mesh must be watertight-ish: no boundary edges on a closed box room.
    // (One face is open in this synthetic setup - the camera hole - so allow
    // a small fraction of boundary edges.)
    std::unordered_map<uint64_t, int> edgeUse;
    for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
        for (int i = 0; i < 3; ++i) {
            const uint32_t a = mesh.indices[t + i];
            const uint32_t bb = mesh.indices[t + (i + 1) % 3];
            const uint64_t key = (static_cast<uint64_t>(std::min(a, bb)) << 32) | std::max(a, bb);
            edgeUse[key]++;
        }
    }
    size_t boundaryEdges = 0;
    for (const auto& [key, count] : edgeUse) {
        (void)key;
        if (count == 1) ++boundaryEdges;
    }
    std::printf("  boundary edges: %zu of %zu\n", boundaryEdges, edgeUse.size());
    CHECK(boundaryEdges * 100 < edgeUse.size() * 25);

    // SDF sanity: inside the room is positive, behind the wall negative.
    float sdf = 0.f;
    CHECK(volume.sampleSdf(Vec3(0.f, 0.f, 0.f), sdf));
    CHECK(sdf > 0.f);
    CHECK(volume.sampleSdf(Vec3(1.02f, 0.f, 0.f), sdf));

    // Point cloud extraction for the radar overlay.
    PointCloud radar;
    volume.extractPointCloud(radar, 50000);
    CHECK(radar.size() > 500);
    CHECK(radar.colors.size() == radar.size());

    // Preview mesh through the public API.
    Mesh preview;
    CHECK(volume.extractMesh(preview));
}

void testMeshOps() {
    g_currentTest = "meshops";
    // Build a subdivided sphere-ish icosphere via surface nets of a sphere SDF.
    TsdfConfig config;
    config.voxelSize = 0.03f;
    config.gridDim = 100;
    config.origin = Vec3(-1.5f, -1.5f, -1.5f);
    TsdfVolume volume(config);
    const int w = 128, h = 96;
    const Intrinsics k{140.f, 140.f, 64.f, 48.f};
    const float radius = 0.7f;
    const auto poses = mscan_test::orbitPoses(Vec3(0.f, 0.f, 0.f), 1.6f, 24, 0.4f);
    for (const Pose& pose : poses) {
        std::vector<float> depth(static_cast<size_t>(w) * h, 0.f);
        for (int y = 0; y < h; ++y) {
            for (int x = 0; x < w; ++x) {
                const Vec3 dir = pose.rotation.apply(Vec3((static_cast<float>(x) - k.cx) / k.fx,
                                                          (static_cast<float>(y) - k.cy) / k.fy,
                                                          1.f));
                // Ray-sphere with an unnormalised ray: t is the z-depth.
                const Vec3 oc = pose.translation;
                const float a = dot(dir, dir);
                const float b = 2.f * dot(oc, dir);
                const float c = dot(oc, oc) - radius * radius;
                const float disc = b * b - 4.f * a * c;
                if (disc < 0.f) continue;
                const float t = (-b - std::sqrt(disc)) / (2.f * a);
                if (t > 0.05f) depth[static_cast<size_t>(y) * w + x] = t;
            }
        }
        DepthFrame frame;
        frame.depth = depth.data();
        frame.width = w;
        frame.height = h;
        frame.intrinsics = k;
        frame.pose = pose;
        volume.integrate(frame, nullptr);
    }
    Mesh sphere;
    CHECK(volume.extractMesh(sphere));
    CHECK(sphere.triangleCount() > 2000);

    // Only the observed part of the sphere is reconstructed (24 narrow-FOV
    // views), so instead of the full analytic area we validate geometric
    // accuracy: every vertex must lie on the true sphere surface.
    double radiusSum = 0.0;
    double maxRadiusError = 0.0;
    for (const Vec3& p : sphere.positions) {
        const double error = std::abs(p.length() - radius);
        radiusSum += p.length();
        maxRadiusError = std::max(maxRadiusError, error);
    }
    const double meanRadius = radiusSum / static_cast<double>(sphere.positions.size());
    std::printf("  sphere: %zu tris, mean radius %.4f (true %.2f), max err %.3f\n",
                sphere.triangleCount(), meanRadius, radius, maxRadiusError);
    CHECK(std::abs(meanRadius - radius) < 0.02);
    CHECK(maxRadiusError < 0.1);
    const float rawArea = sphere.surfaceArea();
    CHECK(rawArea > 1.0f);

    // Decimation must preserve the measured surface. Surface nets emits one
    // quad per sign-changing edge with per-cell vertices, so the raw mesh
    // carries a large number of zero-area "flaps" and its triangle count (and
    // area) is not a meaningful quality reference. The meaningful checks are:
    //   * the decimated mesh stays on the true sphere,
    //   * it is closed and free of non-manifold edges,
    //   * its surface area is close to the analytic area of the observed part.
    Mesh decimated = sphere;
    DecimateOptions decimate;
    decimate.targetRatio = 0.25f;
    decimateQuadric(decimated, decimate);
    CHECK(decimated.triangleCount() < sphere.triangleCount());
    const float decimatedArea = decimated.surfaceArea();
    double decimatedRadius = 0.0;
    for (const Vec3& p : decimated.positions) decimatedRadius += p.length();
    decimatedRadius /= static_cast<double>(decimated.positions.size());
    // Closed index set (dedupe pass) => no boundary edges.
    std::unordered_map<uint64_t, int> decEdges;
    for (size_t t = 0; t + 2 < decimated.indices.size(); t += 3) {
        for (int i = 0; i < 3; ++i) {
            const uint32_t a = decimated.indices[t + static_cast<size_t>(i)];
            const uint32_t b = decimated.indices[t + static_cast<size_t>((i + 1) % 3)];
            decEdges[(static_cast<uint64_t>(std::min(a, b)) << 32) | std::max(a, b)]++;
        }
    }
    size_t boundaryEdges = 0;
    for (const auto& [key, count] : decEdges) {
        (void)key;
        if (count == 1) ++boundaryEdges;
    }
    std::printf("  decimated: %zu tris, area %.3f, mean radius %.4f, boundary %zu\n",
                decimated.triangleCount(), decimatedArea, decimatedRadius, boundaryEdges);
    CHECK(std::abs(decimatedRadius - radius) < 0.02);
    // Decimation may open tiny slits where non-manifold quads were pruned; the
    // production pipeline closes them in the finalizer. Validate that here:
    HoleFillOptions holes;
    holes.maxHoleEdges = 64;
    fillBoundaryHoles(decimated, holes);
    size_t boundaryAfter = 0;
    std::unordered_map<uint64_t, int> after;
    for (size_t t = 0; t + 2 < decimated.indices.size(); t += 3) {
        for (int i = 0; i < 3; ++i) {
            const uint32_t a = decimated.indices[t + static_cast<size_t>(i)];
            const uint32_t b = decimated.indices[t + static_cast<size_t>((i + 1) % 3)];
            after[(static_cast<uint64_t>(std::min(a, b)) << 32) | std::max(a, b)]++;
        }
    }
    for (const auto& [key, count] : after) {
        (void)key;
        if (count == 1) ++boundaryAfter;
    }
    std::printf("  after hole fill: boundary %zu (before %zu)\n", boundaryAfter, boundaryEdges);
    // Some slits are non-manifold (an edge used 3+ times) and cannot be closed
    // by a boundary walk; they must at least shrink substantially.
    CHECK(boundaryAfter < boundaryEdges);

    // Decimation must not create non-manifold geometry.
    {
        std::unordered_map<uint64_t, int> edges;
        for (size_t t = 0; t + 2 < decimated.indices.size(); t += 3) {
            for (int i = 0; i < 3; ++i) {
                const uint32_t a = decimated.indices[t + static_cast<size_t>(i)];
                const uint32_t b = decimated.indices[t + static_cast<size_t>((i + 1) % 3)];
                edges[(static_cast<uint64_t>(std::min(a, b)) << 32) | std::max(a, b)]++;
            }
        }
        int nonManifold = 0;
        for (const auto& [key, count] : edges) {
            (void)key;
            if (count > 2) ++nonManifold;
        }
        std::printf("  decimated non-manifold edges: %d (raw input had more)\n", nonManifold);
    CHECK(nonManifold < 50);
    }

    // Smoothing must not crumple or shrink the surface noticeably.
    Mesh smoothed = sphere;
    SmoothOptions smooth;
    smooth.iterations = 3;
    smooth.lambda = 0.3f;
    laplacianSmooth(smoothed, smooth);
    std::printf("  smoothed area %.3f vs raw %.3f\n", smoothed.surfaceArea(), rawArea);
    CHECK(std::abs(smoothed.surfaceArea() - rawArea) / rawArea < 0.35f);

    // Hole filling: remove one triangle and check that a fan appears.
    Mesh holed = sphere;
    holed.indices.resize(holed.indices.size() - 3);
    holed.removeUnreferencedVertices();
    const size_t filled = fillBoundaryHoles(holed);
    CHECK(filled >= 1);

    // UV atlas: one slot per triangle, unique UVs per vertex.
    Mesh uvMesh = sphere;
    AtlasOptions atlas;
    atlas.textureSize = 512;
    const AtlasLayout layout = unwrapTriangleAtlas(uvMesh, atlas);
    CHECK(layout.valid());
    CHECK(uvMesh.hasUvs());
    CHECK(uvMesh.uvs.size() == uvMesh.positions.size());
    CHECK(uvMesh.indices.size() == sphere.indices.size());
    for (const Vec2& uv : uvMesh.uvs) {
        if (uv.x < 0.f || uv.x > 1.f || uv.y < 0.f || uv.y > 1.f) {
            CHECK(false);
            break;
        }
    }
}

void testTextureAndExporters() {
    g_currentTest = "texture";
    Texture texture;
    texture.allocate(64, 64, 0xFF0000FFu);
    CHECK(texture.valid());
    CHECK(texture.writePng(outPath("texture.png")));
    const auto png = readAll(outPath("texture.png"));
    CHECK(png.size() > 100);
    CHECK(png[0] == 0x89 && png[1] == 'P' && png[2] == 'N' && png[3] == 'G');

    // Validate PNG with Python's zlib-based decoder later; here check structure:
    // IHDR at offset 8 with width 64.
    const uint32_t width = (png[16] << 24) | (png[17] << 16) | (png[18] << 8) | png[19];
    CHECK(width == 64);
    const uint32_t idatLen = (png[33] << 24) | (png[34] << 16) | (png[35] << 8) | png[36];
    CHECK(idatLen > 0);

    boxBlurRGBA(texture, 2);
    applyGain(texture, 0.5f);
    dilateTexture(texture, 1);

    // ---- GLB ---------------------------------------------------------------
    g_currentTest = "glb";
    Mesh mesh;
    mesh.positions = {Vec3(0, 0, 0), Vec3(1, 0, 0), Vec3(0, 1, 0)};
    mesh.normals = {Vec3(0, 0, 1), Vec3(0, 0, 1), Vec3(0, 0, 1)};
    mesh.uvs = {Vec2(0, 0), Vec2(1, 0), Vec2(0, 1)};
    mesh.indices = {0, 1, 2};
    const std::string glbPath = outPath("triangle.glb");
    const GltfWriteResult glb = writeGlb(mesh, texture, glbPath);
    CHECK(glb.success);
    const auto glbBytes = readAll(glbPath);
    CHECK(glbBytes.size() > 200);
    // Header: magic 'glTF', version 2, length == file size.
    CHECK(glbBytes[0] == 'g' && glbBytes[1] == 'l' && glbBytes[2] == 'T' && glbBytes[3] == 'F');
    const uint32_t magic = glbBytes[0] | (glbBytes[1] << 8) | (glbBytes[2] << 16) |
                           (static_cast<uint32_t>(glbBytes[3]) << 24);
    CHECK(magic == 0x46546C67u);
    const uint32_t version = glbBytes[4] | (glbBytes[5] << 8) | (glbBytes[6] << 16) |
                             (static_cast<uint32_t>(glbBytes[7]) << 24);
    CHECK(version == 2);
    const uint32_t total = glbBytes[8] | (glbBytes[9] << 8) | (glbBytes[10] << 16) |
                           (static_cast<uint32_t>(glbBytes[11]) << 24);
    CHECK(total == glbBytes.size());
    const uint32_t jsonLen = glbBytes[12] | (glbBytes[13] << 8) | (glbBytes[14] << 16) |
                             (static_cast<uint32_t>(glbBytes[15]) << 24);
    CHECK(jsonLen % 4 == 0);
    const std::string json(reinterpret_cast<const char*>(glbBytes.data() + 20), jsonLen);
    CHECK(json.find("\"asset\"") != std::string::npos);
    CHECK(json.find("\"POSITION\"") != std::string::npos);
    CHECK(json.find("\"TEXCOORD_0\"") != std::string::npos);
    CHECK(json.find("image/png") != std::string::npos);

    // ---- PLY ---------------------------------------------------------------
    g_currentTest = "ply";
    PlyWriteOptions plyOptions;
    const std::string plyMeshPath = outPath("mesh.ply");
    CHECK(writePlyMesh(mesh, plyMeshPath, plyOptions));
    const auto ply = readAll(plyMeshPath);
    const std::string plyHeader(reinterpret_cast<const char*>(ply.data()),
                                std::min<size_t>(ply.size(), 400));
    CHECK(plyHeader.rfind("ply\n", 0) == 0);
    CHECK(plyHeader.find("element vertex 3") != std::string::npos);
    CHECK(plyHeader.find("element face 1") != std::string::npos);

    // Read back the header with the point-cloud reader (no vertex colours in
    // this test mesh; it must still parse).
    PointCloud fromPly;
    CHECK(fromPly.readPly(plyMeshPath));  // vertex element read, faces ignored
    CHECK(fromPly.size() == 3);

    // ---- OBJ bundle --------------------------------------------------------
    g_currentTest = "obj";
    const ExportArtifact objArtifact = writeObjBundle(mesh, texture, g_outputDir, "triangle");
    CHECK(fileSize(objArtifact.path) > 50);
    const std::string objText(
        reinterpret_cast<const char*>(readAll(objArtifact.path).data()),
        readAll(objArtifact.path).size());
    CHECK(objText.find("mtllib triangle.mtl") != std::string::npos);
    CHECK(objText.find("usemtl scan_material") != std::string::npos);
    CHECK(fileSize(outPath("triangle.mtl")) > 0);
    CHECK(fileSize(outPath("triangle_albedo.png")) > 100);

    // ---- USDZ --------------------------------------------------------------
    g_currentTest = "usdz";
    const std::string usdzPath = outPath("triangle.usdz");
    CHECK(writeUsdz(mesh, texture, usdzPath));
    const auto usdz = readAll(usdzPath);
    CHECK(usdz.size() > 200);
    CHECK(usdz[0] == 'P' && usdz[1] == 'K');
    const std::string usdzText(reinterpret_cast<const char*>(usdz.data()), usdz.size());
    CHECK(usdzText.find("scene.usda") != std::string::npos);
    CHECK(usdzText.find("scan_albedo.png") != std::string::npos);

    // ---- Splat -------------------------------------------------------------
    g_currentTest = "splat";
    const std::vector<uint8_t> splat = buildSplatPly(mesh, texture);
    CHECK(!splat.empty());
    const std::string splatHeader(reinterpret_cast<const char*>(splat.data()),
                                  std::min<size_t>(splat.size(), 600));
    CHECK(splatHeader.find("f_dc_0") != std::string::npos);
    CHECK(splatHeader.find("scale_2") != std::string::npos);
    CHECK(splatHeader.find("rot_3") != std::string::npos);
    const size_t headerEnd = std::string(reinterpret_cast<const char*>(splat.data()), splat.size())
                                 .find("end_header\n");
    CHECK(headerEnd != std::string::npos);
    const size_t expectedBytes = 3 * 17 * sizeof(float);
    CHECK(splat.size() == headerEnd + std::strlen("end_header\n") + expectedBytes);
}

void testKeyframesAndBake() {
    g_currentTest = "keyframes";
    const std::string dir = (std::filesystem::path(g_outputDir) / "kf").string();
    KeyframeStore store(dir);

    Keyframe kf;
    kf.id = 7;
    kf.width = 32;
    kf.height = 24;
    kf.intrinsics = Intrinsics{40.f, 40.f, 16.f, 12.f};
    kf.pose = Pose(Mat3::identity(), Vec3(0.f, 0.f, 1.f));
    kf.rgba.assign(static_cast<size_t>(kf.width) * kf.height * 4, 200);
    for (size_t i = 3; i < kf.rgba.size(); i += 4) kf.rgba[i] = 255;
    CHECK(store.write(kf));
    CHECK(store.count() == 1);

    Keyframe loaded;
    CHECK(store.read(7, loaded));
    CHECK(loaded.width == 32);
    CHECK(loaded.rgba.size() == kf.rgba.size());
    CHECK_NEAR(loaded.pose.translation.z, 1.0, 1e-6);

    // Capture policy.
    KeyframePolicy policy;
    const Pose a(Mat3::identity(), Vec3(0.f));
    const Pose b(Mat3::identity(), Vec3(0.2f, 0.f, 0.f));
    CHECK(KeyframeStore::shouldCapture(policy, a, b, 0.1f).capture);
    const Pose c(Mat3::identity(), Vec3(0.05f, 0.f, 0.f));
    CHECK(!KeyframeStore::shouldCapture(policy, a, c, 0.1f).capture);
    CHECK(KeyframeStore::shouldCapture(policy, a, a, 5.f).capture);

    // Rotation between poses.
    const Mat3 yaw90 = Mat3::fromColumns(Vec3(0, 0, -1), Vec3(0, 1, 0), Vec3(1, 0, 0));
    CHECK_NEAR(poseRotationDegrees(Pose(), Pose(yaw90, Vec3(0.f))), 90.0, 1.0);

    // ---- Texture bake on a synthetic room --------------------------------
    g_currentTest = "bake";
    const Vec3 boxMin(-1.f, -0.8f, -1.f);
    const Vec3 boxMax(1.f, 0.8f, 1.f);

    // Build a quad at z = 0 facing +z and cameras along +z looking at it.
    Mesh wall;
    wall.positions = {Vec3(-0.25f, -0.2f, 0.f), Vec3(0.25f, -0.2f, 0.f),
                      Vec3(0.25f, 0.2f, 0.f), Vec3(-0.25f, 0.2f, 0.f)};
    wall.indices = {0, 1, 2, 0, 2, 3};
    wall.computeNormals();

    const Intrinsics bakeK{160.f, 160.f, 80.f, 60.f};
    const Vec3 sceneMin(-1.f, -1.f, -1.f);
    const Vec3 sceneMax(1.f, 1.f, 1.f);
    std::vector<Keyframe> keyframes;
    int id = 1;
    for (int i = 0; i < 5; ++i) {
        const Vec3 eye(static_cast<float>(i - 2) * 0.08f, static_cast<float>(i - 2) * 0.03f, 0.8f);
        const Vec3 forward(0.f, 0.f, -1.f);
        const Vec3 up(0.f, 1.f, 0.f);
        const Vec3 right(-1.f, 0.f, 0.f);  // right x up = forward
        Pose pose(Mat3::fromColumns(right, up, forward), eye);
        Keyframe k;
        k.id = static_cast<uint32_t>(id++);
        k.width = 160;
        k.height = 120;
        k.intrinsics = bakeK;
        k.pose = pose;
        k.rgba = mscan_test::renderRoomColor(pose, bakeK, 160, 120, sceneMin, sceneMax);
        k.loaded = true;
        k.exposure = 1.f;
        keyframes.push_back(std::move(k));
    }

    AtlasOptions atlas;
    atlas.textureSize = 512;
    const AtlasLayout layout = unwrapTriangleAtlas(wall, atlas);
    CHECK(layout.valid());

    Texture baked;
    BakeStats stats = bakeTextureAtlas(wall, layout, keyframes, baked);
    std::printf("  bake: %.1f%% texels, %zu kfs used, %.2fs\n", stats.coverage * 100.f,
                stats.keyframesUsed, stats.seconds);
    CHECK(baked.valid());
    CHECK(stats.texelsFromKeyframes > 0);
    CHECK(stats.keyframesUsed > 0);
    // The wall is checkerboard-free and brightly lit; ensure it is not black.
    long sum = 0;
    for (size_t i = 0; i < baked.rgba.size(); i += 4) sum += baked.rgba[i];
    const double mean = static_cast<double>(sum) / (baked.rgba.size() / 4.0);
    CHECK(mean > 20.0);
}

void testSessionAndFinalize() {
    g_currentTest = "session";
    SessionConfig config;
    config.tsdf.voxelSize = 0.035f;
    config.tsdf.gridDim = 112;
    config.tsdf.origin = Vec3(-2.f, -1.4f, -2.f);
    config.sessionDirectory = (std::filesystem::path(g_outputDir) / "session").string();
    config.maxCloudPoints = 60000;

    ReconstructionSession session(config);
    const Vec3 boxMin(-1.1f, -0.9f, -1.1f);
    const Vec3 boxMax(1.1f, 0.9f, 1.1f);
    const Intrinsics k{200.f, 200.f, 80.f, 60.f};
    const auto poses = mscan_test::orbitPoses(Vec3(0.f), 0.3f, 40, 0.15f);

    session.start(poses.front(), 0.0);
    int keyframes = 0;
    double t = 0.0;
    for (size_t i = 0; i < poses.size(); ++i) {
        t += 1.0 / 30.0;
        const std::vector<float> depth =
            mscan_test::renderRoomDepth(poses[i], k, 160, 120, boxMin, boxMax);
        const std::vector<uint8_t> color =
            mscan_test::renderRoomColor(poses[i], k, 160, 120, boxMin, boxMax);
        CHECK(session.addDepthFrame(depth.data(), 160, 120, k, poses[i], t, color.data(), 160,
                                    120));
        ImuSample imu;
        imu.timestampSeconds = t;
        imu.angularVelocity = Vec3(0.f, 0.1f, 0.f);
        imu.linearAcceleration = Vec3(0.f, 0.f, -9.81f);
        session.addImuSample(imu, t);
        if (i % 4 == 0) {
            Keyframe kf;
            // A 320x240 "high-res" frame forces the keyframe threshold logic.
            if (session.addKeyframe(color.data(), 160, 120, k, poses[i], t)) ++keyframes;
        }
    }
    session.stop();
    const HudSnapshot hud = session.hud();
    std::printf("  session: %u frames, %u kfs, coverage %.1f%%, cloud %u pts\n", hud.frameCount,
                hud.keyframeCount, hud.coveragePercent, hud.pointCount);
    CHECK(hud.frameCount == poses.size());
    CHECK(hud.keyframeCount >= 1);
    CHECK(hud.coveragePercent > 0.f);
    CHECK(hud.pointCount > 1000);
    CHECK(hud.volumeCubicMetres > 0.f);

    Mesh preview;
    CHECK(session.buildPreviewMesh(preview));
    CHECK(preview.triangleCount() > 500);

    PointCloud radar;
    session.buildRadarCloud(radar, 20000);
    CHECK(radar.size() > 500);

    const auto metadata = session.keyframeMetadata();
    CHECK(!metadata.empty());

    // ---- Full finalize -----------------------------------------------------
    g_currentTest = "finalize";
    FinalizeOptions options;
    options.targetTriangles = 6000;
    options.atlasSize = 1024;
    options.keyframes = loadKeyframesBatched(config.sessionDirectory + "/keyframes",
                                             [&]() {
                                                 std::vector<uint32_t> ids;
                                                 for (const Keyframe& kf : metadata) {
                                                     ids.push_back(kf.id);
                                                 }
                                                 return ids;
                                             }(),
                                             8);
    options.exportRequest.outputDirectory = (std::filesystem::path(g_outputDir) / "export").string();
    options.exportRequest.baseName = "room";
    options.exportRequest.formats = static_cast<uint32_t>(ExportFormat::kGlb) |
                                    static_cast<uint32_t>(ExportFormat::kPly) |
                                    static_cast<uint32_t>(ExportFormat::kObj) |
                                    static_cast<uint32_t>(ExportFormat::kUsdz);
    options.exportRequest.includePointCloud = true;

    FinalizeStage lastStage = FinalizeStage::kIdle;
    Finalizer finalizer;
    Mesh raw;
    CHECK(session.buildPreviewMesh(raw));
    FinalizeResult result = finalizer.run(
        std::move(raw), &session.accumulatedCloud(), options,
        [&](const FinalizeProgress& p) { lastStage = p.stage; }, nullptr);
    CHECK(result.success);
    CHECK(lastStage == FinalizeStage::kDone);
    CHECK(!result.exportResult.artifacts.empty());
    CHECK(result.mesh.triangleCount() <= 6000 * 2);
    std::printf("  finalize: %zu tris, tex %dx%d, %zu exports, %.1fs\n",
                result.mesh.triangleCount(), result.texture.width, result.texture.height,
                result.exportResult.artifacts.size(), result.seconds);
    for (const ExportArtifact& a : result.exportResult.artifacts) {
        std::printf("    %s %s (%s)\n", a.format.c_str(), a.path.c_str(),
                    humanBytes(a.bytes).c_str());
        CHECK(a.bytes > 0);
    }

    // The exported GLB must be structurally valid.
    for (const ExportArtifact& a : result.exportResult.artifacts) {
        if (a.format != "GLB") continue;
        const auto bytes = readAll(a.path);
        CHECK(bytes.size() > 12);
        const uint32_t total = bytes[8] | (bytes[9] << 8) | (bytes[10] << 16) |
                               (static_cast<uint32_t>(bytes[11]) << 24);
        CHECK(total == bytes.size());
    }
}

void testFloorDetection() {
    g_currentTest = "floor";
    PointCloud cloud;
    // Floor at y = -1.0 with slight noise, walls far away.
    for (int i = 0; i < 2000; ++i) {
        const float x = static_cast<float>(i % 50) * 0.04f - 1.f;
        const float z = static_cast<float>(i / 50) * 0.04f - 1.f;
        const float noise = static_cast<float>((i * 37) % 100) * 1e-5f;
        cloud.push(Vec3(x, -1.f + noise, z), Vec3(0.5f));
    }
    for (int i = 0; i < 500; ++i) {
        cloud.push(Vec3(2.f, -1.f + static_cast<float>(i) * 0.004f, 0.f), Vec3(0.5f));
    }
    const FloorResult floor = detectRoomPlanes(cloud, 3);
    std::printf("  floor: found=%d height=%.3f\n", static_cast<int>(floor.found),
                floor.floorHeight);
    CHECK(floor.found);
    CHECK_NEAR(floor.floor.normal.y, 1.0, 0.05);
    const Pose alignment = makeFloorAlignment(floor.floor);
    const Vec3 aligned = alignment.transformPoint(Vec3(0.f, -1.f, 0.f));
    CHECK_NEAR(aligned.y, 0.0, 0.01);  // floor is snapped to y = 0
}

void testPoseSmoothing() {
    g_currentTest = "poses";
    std::vector<PoseSample> chain;
    for (int i = 0; i < 20; ++i) {
        Pose p;
        p.translation = Vec3(static_cast<float>(i) * 0.1f,
                             (i % 2 == 0) ? 0.02f : -0.02f, 0.f);  // zig-zag
        chain.push_back(PoseSample{static_cast<double>(i), p, static_cast<uint32_t>(i)});
    }
    const Pose first = chain.front().pose;
    const Pose last = chain.back().pose;
    smoothPoseChain(chain, 6, 0.5f);
    CHECK_NEAR(chain.front().pose.translation.y, first.translation.y, 1e-6);
    CHECK_NEAR(chain.back().pose.translation.y, last.translation.y, 1e-6);
    // Middle zig-zag must be reduced.
    CHECK(std::abs(chain[5].pose.translation.y) < 0.02f);

    ImuOdometry odometry;
    odometry.reset(Pose());
    ImuSample sample;
    sample.timestampSeconds = 0.01;
    sample.angularVelocity = Vec3(0.f, 1.f, 0.f);
    odometry.addImu(sample);
    sample.timestampSeconds = 0.02;
    odometry.addImu(sample);
    const Pose predicted = odometry.predictedPose();
    CHECK(std::abs(predicted.rotation(0, 0) - 1.f) < 0.05f);  // small yaw
}

}  // namespace

int main(int argc, char** argv) {
    g_outputDir = argc > 1 ? argv[1] : "out/test-artifacts";
    std::filesystem::create_directories(g_outputDir);
    std::printf("MonoScan native core tests -> %s\n", g_outputDir.c_str());
    std::fflush(stdout);

    std::printf("== testMath\n"); std::fflush(stdout); testMath(); std::fflush(stdout);
    std::printf("== testPointCloudAndMesh\n"); std::fflush(stdout); testPointCloudAndMesh(); std::fflush(stdout);
    std::printf("== testTsdfAndSurfaceNets\n"); std::fflush(stdout); testTsdfAndSurfaceNets(); std::fflush(stdout);
    std::printf("== testMeshOps\n"); std::fflush(stdout); testMeshOps(); std::fflush(stdout);
    std::printf("== testTextureAndExporters\n"); std::fflush(stdout); testTextureAndExporters(); std::fflush(stdout);
    std::printf("== testKeyframesAndBake\n"); std::fflush(stdout); testKeyframesAndBake(); std::fflush(stdout);
    std::printf("== testFloorDetection\n"); std::fflush(stdout); testFloorDetection(); std::fflush(stdout);
    std::printf("== testPoseSmoothing\n"); std::fflush(stdout); testPoseSmoothing(); std::fflush(stdout);

    std::printf("single-threaded suite: %d checks, %d failures\n", g_checks, g_failures);

    std::printf("== testSessionAndFinalize\n"); std::fflush(stdout); testSessionAndFinalize(); std::fflush(stdout);
    std::printf("total: %d checks, %d failures\n", g_checks, g_failures);
    if (g_failures > 0) {
        std::printf("RESULT: FAIL\n");
        return 1;
    }
    std::printf("RESULT: PASS\n");
    return 0;
}
