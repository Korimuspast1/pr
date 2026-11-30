#include "mscan/splat_exporter.h"

#include <cmath>
#include <cstring>
#include <fstream>
#include <random>
#include <sstream>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "Splat";

// Inverse of the SH C0 normalisation (0.28209479177387814).
constexpr float kShC0 = 0.28209479177387814f;

struct Splat {
    float pos[3];
    float normal[3];
    float fdc[3];
    float opacity;
    float scale[3];
    float rot[4];
};

void appendFloat(std::vector<uint8_t>& out, float v) {
    uint8_t bytes[4];
    std::memcpy(bytes, &v, 4);
    out.insert(out.end(), bytes, bytes + 4);
}

}  // namespace

std::vector<uint8_t> buildSplatPly(const Mesh& mesh, const Texture& texture,
                                   const SplatOptions& options) {
    std::vector<uint8_t> out;
    if (mesh.empty()) return out;

    const size_t vertexCount = mesh.positions.size();
    const bool useTexture = options.sampleTexture && texture.valid() &&
                            mesh.hasUvs();
    const bool hasColors = mesh.hasColors();
    std::mt19937 rng(options.seed);
    std::uniform_real_distribution<float> jitter(-0.5f, 0.5f);

    std::ostringstream header;
    header << "ply\nformat binary_little_endian 1.0\n"
           << "comment 3D Gaussian Splatting export by MonoScan3D\n"
           << "element vertex " << vertexCount << "\n";
    const char* props[] = {"x", "y", "z", "nx", "ny", "nz", "f_dc_0", "f_dc_1", "f_dc_2",
                           "opacity", "scale_0", "scale_1", "scale_2", "rot_0", "rot_1",
                           "rot_2", "rot_3"};
    for (const char* p : props) header << "property float " << p << "\n";
    header << "end_header\n";
    const std::string headerStr = header.str();
    out.insert(out.end(), headerStr.begin(), headerStr.end());

    for (size_t i = 0; i < vertexCount; ++i) {
        const Vec3& p = mesh.positions[i];
        Vec3 n = mesh.hasNormals() ? mesh.normals[i] : Vec3(0.f, 1.f, 0.f);
        if (n.lengthSquared() < 0.5f) n = Vec3(0.f, 1.f, 0.f);

        // Colour: prefer the baked atlas (matches what the user sees).
        Vec3 color(0.8f, 0.8f, 0.8f);
        if (useTexture) {
            const Vec2 uv = mesh.uvs[i];
            const int x = std::min(texture.width - 1,
                                   std::max(0, static_cast<int>(uv.x * texture.width)));
            const int y = std::min(texture.height - 1,
                                   std::max(0, static_cast<int>((1.f - uv.y) * texture.height)));
            const size_t idx = (static_cast<size_t>(y) * texture.width + x) * 4;
            color = Vec3(texture.rgba[idx] / 255.f, texture.rgba[idx + 1] / 255.f,
                         texture.rgba[idx + 2] / 255.f);
        } else if (hasColors) {
            color = mesh.colors[i];
        }

        // Flatten along the normal, keep the other axes round.
        const float base = options.scaleMetres * (0.9f + 0.2f * jitter(rng));
        const Vec3 scale(0.35f * base, 0.35f * base, base);
        // Store log-scales as required by the 3DGS format.
        const Vec3 logScale(std::log(std::max(1e-6f, scale.x)),
                            std::log(std::max(1e-6f, scale.y)),
                            std::log(std::max(1e-6f, scale.z)));

        // Rotation aligning local +Z with the surface normal (quaternion).
        Vec3 axis = cross(Vec3(0.f, 0.f, 1.f), n);
        const float axisLen = axis.length();
        float qx = 0.f, qy = 0.f, qz = 0.f, qw = 1.f;
        if (axisLen > 1e-6f) {
            axis = axis / axisLen;
            const float angle = std::acos(clampf(n.z, -1.f, 1.f));
            const float s = std::sin(angle * 0.5f);
            qx = axis.x * s;
            qy = axis.y * s;
            qz = axis.z * s;
            qw = std::cos(angle * 0.5f);
        } else if (n.z < 0.f) {
            qx = 1.f;
            qw = 0.f;
        }

        Splat splat{};
        splat.pos[0] = p.x;
        splat.pos[1] = p.y;
        splat.pos[2] = p.z;
        splat.normal[0] = n.x;
        splat.normal[1] = n.y;
        splat.normal[2] = n.z;
        splat.fdc[0] = (color.x - 0.5f) / kShC0;
        splat.fdc[1] = (color.y - 0.5f) / kShC0;
        splat.fdc[2] = (color.z - 0.5f) / kShC0;
        splat.opacity = options.opacity;  // already in logit-friendly range
        splat.scale[0] = logScale.x;
        splat.scale[1] = logScale.y;
        splat.scale[2] = logScale.z;
        splat.rot[0] = qw;
        splat.rot[1] = qx;
        splat.rot[2] = qy;
        splat.rot[3] = qz;

        const float* flat = reinterpret_cast<const float*>(&splat);
        for (size_t f = 0; f < sizeof(Splat) / sizeof(float); ++f) appendFloat(out, flat[f]);
    }
    MSCAN_LOG_INFO(kTag, "built %zu gaussians (%.2f MB)", vertexCount,
                   out.size() / (1024.0 * 1024.0));
    return out;
}

bool writeSplatPly(const Mesh& mesh, const Texture& texture, const std::string& path,
                   const SplatOptions& options) {
    const std::vector<uint8_t> payload = buildSplatPly(mesh, texture, options);
    if (payload.empty()) return false;
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out) return false;
    out.write(reinterpret_cast<const char*>(payload.data()),
              static_cast<std::streamsize>(payload.size()));
    return static_cast<bool>(out);
}

}  // namespace mscan
