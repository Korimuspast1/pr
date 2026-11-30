#include "mscan/ply_writer.h"

#include <cstdint>
#include <fstream>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "PlyWriter";

}  // namespace

bool writePlyMesh(const Mesh& mesh, const std::string& path, const PlyWriteOptions& options) {
    if (mesh.empty()) {
        MSCAN_LOG_WARN(kTag, "refusing to write empty mesh to %s", path.c_str());
        return false;
    }
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out) return false;

    const bool colors = options.writeColors && mesh.hasColors();
    const bool normals = options.writeNormals && mesh.hasNormals();

    out << "ply\n";
    out << (options.binary ? "format binary_little_endian 1.0\n" : "format ascii 1.0\n");
    out << "comment " << options.comment << "\n";
    out << "element vertex " << mesh.positions.size() << "\n";
    out << "property float x\nproperty float y\nproperty float z\n";
    if (normals) out << "property float nx\nproperty float ny\nproperty float nz\n";
    if (colors) out << "property uchar red\nproperty uchar green\nproperty uchar blue\n";
    out << "element face " << mesh.triangleCount() << "\n";
    out << "property list uchar int vertex_indices\n";
    out << "end_header\n";

    if (options.binary) {
        for (size_t i = 0; i < mesh.positions.size(); ++i) {
            const Vec3& p = mesh.positions[i];
            out.write(reinterpret_cast<const char*>(&p.x), 4);
            out.write(reinterpret_cast<const char*>(&p.y), 4);
            out.write(reinterpret_cast<const char*>(&p.z), 4);
            if (normals) {
                const Vec3& n = mesh.normals[i];
                out.write(reinterpret_cast<const char*>(&n.x), 4);
                out.write(reinterpret_cast<const char*>(&n.y), 4);
                out.write(reinterpret_cast<const char*>(&n.z), 4);
            }
            if (colors) {
                const Vec3& c = mesh.colors[i];
                const uint8_t rgb[3] = {
                    static_cast<uint8_t>(clampf(c.x, 0.f, 1.f) * 255.f),
                    static_cast<uint8_t>(clampf(c.y, 0.f, 1.f) * 255.f),
                    static_cast<uint8_t>(clampf(c.z, 0.f, 1.f) * 255.f)};
                out.write(reinterpret_cast<const char*>(rgb), 3);
            }
        }
        for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
            out.put(static_cast<char>(3));
            for (int k = 0; k < 3; ++k) {
                const int32_t idx = static_cast<int32_t>(mesh.indices[t + static_cast<size_t>(k)]);
                out.write(reinterpret_cast<const char*>(&idx), 4);
            }
        }
    } else {
        for (size_t i = 0; i < mesh.positions.size(); ++i) {
            const Vec3& p = mesh.positions[i];
            out << p.x << ' ' << p.y << ' ' << p.z;
            if (normals) {
                const Vec3& n = mesh.normals[i];
                out << ' ' << n.x << ' ' << n.y << ' ' << n.z;
            }
            if (colors) {
                const Vec3& c = mesh.colors[i];
                out << ' ' << static_cast<int>(clampf(c.x, 0.f, 1.f) * 255.f) << ' '
                    << static_cast<int>(clampf(c.y, 0.f, 1.f) * 255.f) << ' '
                    << static_cast<int>(clampf(c.z, 0.f, 1.f) * 255.f);
            }
            out << '\n';
        }
        for (size_t t = 0; t + 2 < mesh.indices.size(); t += 3) {
            out << "3 " << mesh.indices[t] << ' ' << mesh.indices[t + 1] << ' '
                << mesh.indices[t + 2] << '\n';
        }
    }

    MSCAN_LOG_INFO(kTag, "wrote %s (%zu verts, %zu faces)", path.c_str(), mesh.vertexCount(),
                   mesh.triangleCount());
    return static_cast<bool>(out);
}

bool writePlyPoints(const PointCloud& cloud, const std::string& path, bool binary,
                    const std::string& comment) {
    if (cloud.empty()) return false;
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out) return false;

    const bool colors = cloud.colors.size() == cloud.positions.size();
    const bool normals = cloud.normals.size() == cloud.positions.size();

    out << "ply\n";
    out << (binary ? "format binary_little_endian 1.0\n" : "format ascii 1.0\n");
    out << "comment " << comment << "\n";
    out << "element vertex " << cloud.positions.size() << "\n";
    out << "property float x\nproperty float y\nproperty float z\n";
    if (normals) out << "property float nx\nproperty float ny\nproperty float nz\n";
    if (colors) out << "property uchar red\nproperty uchar green\nproperty uchar blue\n";
    out << "end_header\n";

    const auto to8 = [](float v) { return static_cast<uint8_t>(clampf(v, 0.f, 1.f) * 255.f); };
    for (size_t i = 0; i < cloud.positions.size(); ++i) {
        const Vec3& p = cloud.positions[i];
        if (binary) {
            out.write(reinterpret_cast<const char*>(&p.x), 4);
            out.write(reinterpret_cast<const char*>(&p.y), 4);
            out.write(reinterpret_cast<const char*>(&p.z), 4);
            if (normals) {
                const Vec3& n = cloud.normals[i];
                out.write(reinterpret_cast<const char*>(&n.x), 4);
                out.write(reinterpret_cast<const char*>(&n.y), 4);
                out.write(reinterpret_cast<const char*>(&n.z), 4);
            }
            if (colors) {
                const Vec3& c = cloud.colors[i];
                const uint8_t rgb[3] = {to8(c.x), to8(c.y), to8(c.z)};
                out.write(reinterpret_cast<const char*>(rgb), 3);
            }
        } else {
            out << p.x << ' ' << p.y << ' ' << p.z;
            if (normals) out << ' ' << cloud.normals[i].x << ' ' << cloud.normals[i].y << ' '
                             << cloud.normals[i].z;
            if (colors) {
                out << ' ' << static_cast<int>(to8(cloud.colors[i].x)) << ' '
                    << static_cast<int>(to8(cloud.colors[i].y)) << ' '
                    << static_cast<int>(to8(cloud.colors[i].z));
            }
            out << '\n';
        }
    }
    return static_cast<bool>(out);
}

}  // namespace mscan
