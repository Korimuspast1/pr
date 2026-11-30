#include "mscan/export_manager.h"

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <vector>

#include "mscan/gltf_writer.h"
#include "mscan/log.h"
#include "mscan/ply_writer.h"
#include "mscan/texture_baker.h"

namespace mscan {
namespace {

constexpr const char* kTag = "Export";

// --- Minimal ZIP writer (store method only) --------------------------------
// USDZ requires uncompressed entries; the OBJ bundle benefits from the same
// no-dependency code path. A CRC-32 table is generated once.
struct ZipEntry {
    std::string name;
    std::vector<uint8_t> data;
};

uint32_t crc32Buffer(const uint8_t* data, size_t len) {
    static uint32_t table[256];
    static bool ready = false;
    if (!ready) {
        for (uint32_t n = 0; n < 256; ++n) {
            uint32_t c = n;
            for (int k = 0; k < 8; ++k) c = (c & 1u) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
            table[n] = c;
        }
        ready = true;
    }
    uint32_t c = 0xFFFFFFFFu;
    for (size_t i = 0; i < len; ++i) c = table[(c ^ data[i]) & 0xFFu] ^ (c >> 8);
    return c ^ 0xFFFFFFFFu;
}

void putU16(std::vector<uint8_t>& out, uint16_t v) {
    out.push_back(static_cast<uint8_t>(v & 0xFF));
    out.push_back(static_cast<uint8_t>(v >> 8));
}

void putU32(std::vector<uint8_t>& out, uint32_t v) {
    out.push_back(static_cast<uint8_t>(v & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 8) & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 16) & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 24) & 0xFF));
}

bool writeZip(const std::string& path, const std::vector<ZipEntry>& entries) {
    std::vector<uint8_t> out;
    struct Central {
        std::string name;
        uint32_t crc = 0;
        uint32_t size = 0;
        uint32_t offset = 0;
    };
    std::vector<Central> central;

    for (const ZipEntry& entry : entries) {
        Central c;
        c.name = entry.name;
        c.crc = crc32Buffer(entry.data.data(), entry.data.size());
        c.size = static_cast<uint32_t>(entry.data.size());
        c.offset = static_cast<uint32_t>(out.size());

        putU32(out, 0x04034b50u);          // local file header
        putU16(out, 20);                    // version needed
        putU16(out, 0);                     // flags
        putU16(out, 0);                     // method: store
        putU16(out, 0);                     // mod time
        putU16(out, 0);                     // mod date
        putU32(out, c.crc);
        putU32(out, c.size);
        putU32(out, c.size);
        putU16(out, static_cast<uint16_t>(entry.name.size()));
        putU16(out, 0);                     // extra field length
        out.insert(out.end(), entry.name.begin(), entry.name.end());
        out.insert(out.end(), entry.data.begin(), entry.data.end());
        central.push_back(c);
    }

    const uint32_t centralStart = static_cast<uint32_t>(out.size());
    for (const Central& c : central) {
        putU32(out, 0x02014b50u);
        putU16(out, 20);  // version made by
        putU16(out, 20);  // version needed
        putU16(out, 0);
        putU16(out, 0);
        putU16(out, 0);
        putU16(out, 0);
        putU32(out, c.crc);
        putU32(out, c.size);
        putU32(out, c.size);
        putU16(out, static_cast<uint16_t>(c.name.size()));
        putU16(out, 0);
        putU16(out, 0);
        putU16(out, 0);
        putU16(out, 0);
        putU32(out, 0);
        putU32(out, c.offset);
        out.insert(out.end(), c.name.begin(), c.name.end());
    }
    const uint32_t centralSize = static_cast<uint32_t>(out.size()) - centralStart;
    putU32(out, 0x06054b50u);  // end of central directory
    putU16(out, 0);
    putU16(out, 0);
    putU16(out, static_cast<uint16_t>(central.size()));
    putU16(out, static_cast<uint16_t>(central.size()));
    putU32(out, centralSize);
    putU32(out, centralStart);
    putU16(out, 0);

    std::ofstream f(path, std::ios::binary | std::ios::trunc);
    if (!f) return false;
    f.write(reinterpret_cast<const char*>(out.data()), static_cast<std::streamsize>(out.size()));
    return static_cast<bool>(f);
}

std::vector<uint8_t> readFileBytes(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) return {};
    return std::vector<uint8_t>(std::istreambuf_iterator<char>(in),
                                std::istreambuf_iterator<char>());
}

size_t fileSize(const std::string& path) {
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    return in ? static_cast<size_t>(in.tellg()) : 0;
}

namespace fs = std::filesystem;

std::string joinPath(const std::string& dir, const std::string& name) {
    if (dir.empty()) return name;
    if (dir.back() == '/' || dir.back() == '\\') return dir + name;
    return dir + "/" + name;
}

// USDA scene used for USDZ export (textured mesh, Y-up, metre units).
std::string buildUsda(const Mesh& mesh, const std::string& textureName, const std::string& name) {
    std::ostringstream usda;
    usda.setf(std::ios::fixed);
    usda.precision(6);
    usda << "#usda 1.0\n(\n    defaultPrim = \"" << name << "\"\n    metersPerUnit = 1\n"
         << "    upAxis = \"Y\"\n)\n\n";
    usda << "def Xform \"" << name << "\"\n{\n    def Mesh \"geom\"\n    {\n";
    usda << "        int[] faceVertexCounts = [";
    for (size_t t = 0; t < mesh.triangleCount(); ++t) {
        usda << (t == 0 ? "3" : ", 3");
    }
    usda << "]\n        int[] faceVertexIndices = [";
    for (size_t i = 0; i < mesh.indices.size(); ++i) {
        usda << (i == 0 ? "" : ", ") << mesh.indices[i];
    }
    usda << "]\n        point3f[] points = [";
    for (size_t i = 0; i < mesh.positions.size(); ++i) {
        const Vec3& p = mesh.positions[i];
        usda << (i == 0 ? "" : ", ") << "(" << p.x << ", " << p.y << ", " << p.z << ")";
    }
    usda << "]\n";
    if (mesh.hasNormals()) {
        usda << "        normal3f[] normals = [";
        for (size_t i = 0; i < mesh.normals.size(); ++i) {
            const Vec3& n = mesh.normals[i];
            usda << (i == 0 ? "" : ", ") << "(" << n.x << ", " << n.y << ", " << n.z << ")";
        }
        usda << "] (\n            interpolation = \"vertex\"\n        )\n";
    }
    if (mesh.hasUvs() && !textureName.empty()) {
        usda << "        texCoord2f[] primvars:st = [";
        for (size_t i = 0; i < mesh.uvs.size(); ++i) {
            usda << (i == 0 ? "" : ", ") << "(" << mesh.uvs[i].x << ", " << mesh.uvs[i].y << ")";
        }
        usda << "] (\n            interpolation = \"vertex\"\n        )\n";
        usda << "        rel material:binding = </" << name << "/material>\n";
        usda << "    }\n    def Material \"material\"\n    {\n";
        usda << "        token outputs:surface.connect = </" << name << "/material/shader.outputs:surface>\n";
        usda << "        def Shader \"shader\"\n        {\n";
        usda << "            uniform token info:id = \"UsdPreviewSurface\"\n";
        usda << "            color3f inputs:diffuseColor.connect = </" << name
             << "/material/tex.outputs:rgb>\n";
        usda << "            float inputs:roughness = 0.85\n";
        usda << "            float inputs:metallic = 0\n";
        usda << "            token outputs:surface\n        }\n";
        usda << "        def Shader \"stReader\"\n        {\n";
        usda << "            uniform token info:id = \"UsdPrimvarReader_float2\"\n";
        usda << "            token inputs:varname = \"st\"\n";
        usda << "            float2 outputs:result\n        }\n";
        usda << "        def Shader \"tex\"\n        {\n";
        usda << "            uniform token info:id = \"UsdUVTexture\"\n";
        usda << "            asset inputs:file = @./" << textureName << "@\n";
        usda << "            float2 inputs:st.connect = </" << name
             << "/material/stReader.outputs:result>\n";
        usda << "            float3 outputs:rgb\n        }\n    }\n";
        usda << "}\n";
    } else {
        usda << "    }\n}\n";
    }
    return usda.str();
}

}  // namespace

std::string humanBytes(size_t bytes) {
    char buf[64];
    if (bytes >= (1u << 30)) std::snprintf(buf, sizeof(buf), "%.2f GB", bytes / double(1u << 30));
    else if (bytes >= (1u << 20)) std::snprintf(buf, sizeof(buf), "%.1f MB", bytes / double(1u << 20));
    else if (bytes >= (1u << 10)) std::snprintf(buf, sizeof(buf), "%.1f KB", bytes / double(1u << 10));
    else std::snprintf(buf, sizeof(buf), "%zu B", bytes);
    return buf;
}

ExportArtifact writeObjBundle(const Mesh& mesh, const Texture& texture,
                              const std::string& directory, const std::string& baseName) {
    ExportArtifact artifact;
    const std::string objPath = joinPath(directory, baseName + ".obj");
    const std::string mtlPath = joinPath(directory, baseName + ".mtl");
    const std::string pngPath = joinPath(directory, baseName + "_albedo.png");
    const bool hasTexture = texture.valid() && mesh.hasUvs();

    // The mesh writer already emits v/vt/vn and f records; the material wiring
    // is prepended by rewriting the header through a small companion MTL file.
    if (!mesh.writeObj(objPath)) {
        artifact.format = "OBJ";
        artifact.path = objPath;
        return artifact;
    }

    if (hasTexture) {
        texture.writePng(pngPath);
        std::ofstream mtl(mtlPath);
        if (mtl) {
            mtl << "# MonoScan3D material\nnewmtl scan_material\n"
                << "Ka 1.000 1.000 1.000\nKd 1.000 1.000 1.000\nKs 0.000 0.000 0.000\n"
                << "d 1.0\nillum 1\n"
                << "map_Kd " << baseName << "_albedo.png\n";
        }
        // Prepend the mtllib/usemtl references (OBJ allows them anywhere).
        std::ifstream in(objPath);
        std::ostringstream content;
        content << "# MonoScan3D OBJ export\nmtllib " << baseName << ".mtl\nusemtl scan_material\n";
        content << in.rdbuf();
        in.close();
        std::ofstream out(objPath, std::ios::trunc);
        out << content.str();
    }

    artifact.path = objPath;
    artifact.format = "OBJ";
    artifact.bytes = fileSize(objPath) + fileSize(mtlPath) + fileSize(pngPath);
    return artifact;
}

bool writeUsdz(const Mesh& mesh, const Texture& texture, const std::string& path) {
    if (mesh.empty()) return false;
    std::vector<ZipEntry> entries;
    const bool hasTexture = texture.valid() && mesh.hasUvs();
    const std::string textureName = hasTexture ? "scan_albedo.png" : "";

    const std::string usda = buildUsda(mesh, textureName, "MonoScanScene");
    ZipEntry scene;
    scene.name = "scene.usda";
    scene.data.assign(usda.begin(), usda.end());
    entries.push_back(std::move(scene));

    if (hasTexture) {
        // Let the PNG writer produce the file, then embed it.
        const std::string tmp = path + ".albedo.tmp.png";
        if (texture.writePng(tmp)) {
            ZipEntry tex;
            tex.name = textureName;
            tex.data = readFileBytes(tmp);
            entries.push_back(std::move(tex));
            std::remove(tmp.c_str());
        }
    }
    return writeZip(path, entries);
}

ExportResult exportModel(const Mesh& mesh, const PointCloud* cloud,
                         const ExportRequest& request) {
    ExportResult result;
    if (mesh.empty() && (cloud == nullptr || cloud->empty())) {
        result.error = "nothing to export";
        return result;
    }

    const std::string dir = request.outputDirectory;
    const std::string base = request.baseName;
    const auto addArtifact = [&](const std::string& path, const std::string& format) {
        ExportArtifact a;
        a.path = path;
        a.format = format;
        a.bytes = fileSize(path);
        result.artifacts.push_back(a);
    };

    if (hasFormat(request.formats, ExportFormat::kGlb) && !mesh.empty()) {
        GltfWriteOptions options;
        options.assetName = base;
        options.metallic = request.gltf.metallic;
        options.roughness = request.gltf.roughness;
        const std::string path = joinPath(dir, base + ".glb");
        const GltfWriteResult r = writeGlb(mesh, request.texture, path, options);
        if (!r.success) result.error += "GLB: " + r.message + ";";
        else addArtifact(path, "GLB");
    }

    if (hasFormat(request.formats, ExportFormat::kObj) && !mesh.empty()) {
        if (request.zipObjBundle) {
            // Bundle into a ZIP next to the working directory copy.
            const std::string tmpDir = joinPath(dir, ".obj_bundle");
            std::error_code ec;
            fs::create_directories(tmpDir, ec);
            writeObjBundle(mesh, request.texture, tmpDir, base);
            std::vector<ZipEntry> entries;
            const std::vector<std::string> files = {
                joinPath(tmpDir, base + ".obj"), joinPath(tmpDir, base + ".mtl"),
                joinPath(tmpDir, base + "_albedo.png")};
            for (const std::string& f : files) {
                std::vector<uint8_t> bytes = readFileBytes(f);
                if (bytes.empty()) continue;
                ZipEntry e;
                e.name = f.substr(f.find_last_of('/') + 1);
                e.data = std::move(bytes);
                entries.push_back(std::move(e));
            }
            const std::string zipPath = joinPath(dir, base + "_obj.zip");
            if (writeZip(zipPath, entries)) {
                addArtifact(zipPath, "ZIP");
            } else {
                result.error += "OBJ bundle zip failed;";
            }
            for (const std::string& f : files) std::remove(f.c_str());
        } else {
            const ExportArtifact obj = writeObjBundle(mesh, request.texture, dir, base);
            addArtifact(obj.path, obj.format);
        }
    }

    if (hasFormat(request.formats, ExportFormat::kPly) && !mesh.empty()) {
        PlyWriteOptions options;
        options.writeColors = mesh.hasColors();
        options.writeNormals = true;
        const std::string path = joinPath(dir, base + ".ply");
        if (writePlyMesh(mesh, path, options)) addArtifact(path, "PLY");
        else result.error += "PLY failed;";
    }

    if (hasFormat(request.formats, ExportFormat::kPointCloud) && cloud != nullptr &&
        !cloud->empty()) {
        const std::string path = joinPath(dir, base + "_points.ply");
        if (writePlyPoints(*cloud, path, true)) addArtifact(path, "PCD");
        else result.error += "point cloud failed;";
    }

    if (hasFormat(request.formats, ExportFormat::kUsdz) && !mesh.empty()) {
        const std::string path = joinPath(dir, base + ".usdz");
        if (writeUsdz(mesh, request.texture, path)) addArtifact(path, "USDZ");
        else result.error += "USDZ failed;";
    }

    if (hasFormat(request.formats, ExportFormat::kSplat) && !request.splatPly.empty()) {
        const std::string path = joinPath(dir, base + "_splat.ply");
        std::ofstream out(path, std::ios::binary | std::ios::trunc);
        out.write(reinterpret_cast<const char*>(request.splatPly.data()),
                  static_cast<std::streamsize>(request.splatPly.size()));
        if (out) addArtifact(path, "SPLAT");
        else result.error += "SPLAT failed;";
    }

    result.success = !result.artifacts.empty();
    if (!result.success && result.error.empty()) result.error = "no artifacts produced";
    MSCAN_LOG_INFO(kTag, "export finished: %zu artifacts, success=%d", result.artifacts.size(),
                   static_cast<int>(result.success));
    return result;
}

}  // namespace mscan
