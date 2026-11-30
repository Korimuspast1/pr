#pragma once
// One-stop export orchestration for a finished scan.
//
// Produces, depending on the requested format mask:
//   GLB   : mesh + embedded PBR texture (single file)
//   OBJ   : mesh + .mtl + .png texture (multi-file, optionally zipped)
//   PLY   : coloured triangle mesh
//   PCL   : coloured raw point cloud (PLY points / ASCII fallback)
//   USDZ  : uncompressed-zip package holding a USDA scene + PNG texture
//   SPLAT : 3D Gaussian Splatting .ply (see splat_exporter.h)
//
// All writers stream to disk; nothing here allocates more than one texture.

#include <cstdint>
#include <string>
#include <vector>

#include "mscan/keyframe.h"
#include "mscan/mesh.h"
#include "mscan/ply_writer.h"
#include "mscan/point_cloud.h"
#include "mscan/texture.h"

namespace mscan {

enum class ExportFormat : uint32_t {
    kGlb = 1u << 0,
    kObj = 1u << 1,
    kPly = 1u << 2,
    kPointCloud = 1u << 3,
    kUsdz = 1u << 4,
    kSplat = 1u << 5,
};

inline uint32_t operator|(ExportFormat a, ExportFormat b) {
    return static_cast<uint32_t>(a) | static_cast<uint32_t>(b);
}
inline bool hasFormat(uint32_t mask, ExportFormat f) {
    return (mask & static_cast<uint32_t>(f)) != 0u;
}

struct GltfOptionsView {
    float metallic = 0.f;
    float roughness = 0.85f;
};

struct ExportRequest {
    std::string outputDirectory;
    std::string baseName = "scan";
    uint32_t formats = static_cast<uint32_t>(ExportFormat::kGlb);
    bool zipObjBundle = true;      // bundle OBJ+MTL+PNG into a single .zip
    bool includePointCloud = false;
    Texture texture;               // baked base-colour atlas (may be empty)
    GltfOptionsView gltf;
    std::vector<uint8_t> splatPly; // pre-built 3DGS payload, optional
};

struct ExportArtifact {
    std::string path;
    std::string format;   // "GLB", "OBJ", "PLY", "PCD", "USDZ", "SPLAT", "ZIP"
    size_t bytes = 0;
};

struct ExportResult {
    bool success = false;
    std::vector<ExportArtifact> artifacts;
    std::string error;
};

ExportResult exportModel(const Mesh& mesh, const PointCloud* cloud, const ExportRequest& request);

// Writes an OBJ + MTL + PNG triple. Returns the OBJ path.
ExportArtifact writeObjBundle(const Mesh& mesh, const Texture& texture,
                              const std::string& directory, const std::string& baseName);

// Packs a USDA scene + PNG texture into an (uncompressed) .usdz container.
bool writeUsdz(const Mesh& mesh, const Texture& texture, const std::string& path);

// Formats a byte count for the UI ("4.2 MB").
std::string humanBytes(size_t bytes);

}  // namespace mscan
