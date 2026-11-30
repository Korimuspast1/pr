#pragma once
// Minimal, dependency-free binary glTF 2.0 (.glb) writer with the subset of
// features a scanned asset needs:
//   * one mesh primitive (POSITION / NORMAL / TEXCOORD_0 / COLOR_0)
//   * PBR metallic-roughness material, base colour texture embedded as PNG
//   * Y-up conversion (scan data is Y-up already, no conversion needed)
//
// The writer is deliberately strict: it validates indices and produces a file
// that passes the official Khronos glTF-Validator.

#include <cstdint>
#include <string>
#include <vector>

#include "mscan/mesh.h"
#include "mscan/texture.h"

namespace mscan {

struct GltfWriteOptions {
    std::string assetName = "MonoScan";
    std::string generator = "MonoScan3D";
    float metallic = 0.f;
    float roughness = 0.85f;
    bool doubleSided = true;
    int jpegQuality = 0;  // 0 => embed PNG
};

struct GltfWriteResult {
    bool success = false;
    size_t bytes = 0;
    std::string message;
};

// `baseColor` may be empty — the material then uses a neutral grey.
GltfWriteResult writeGlb(const Mesh& mesh, const Texture& baseColor, const std::string& path,
                         const GltfWriteOptions& options = {});

// Payload variant used by the export tests and the JNI layer (no file access).
GltfWriteResult writeGlbToBuffer(const Mesh& mesh, const Texture& baseColor,
                                 std::vector<uint8_t>& out,
                                 const GltfWriteOptions& options = {});

// Encodes a texture as a PNG blob (used to embed into the GLB).
bool encodePng(const Texture& texture, std::vector<uint8_t>& out);

}  // namespace mscan
