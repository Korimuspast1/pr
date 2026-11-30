#pragma once
// 3D Gaussian Splatting (.ply) export.
//
// We do not ship a full on-device training loop; instead, scanned geometry and
// keyframes are converted into an initial Gaussian set: one isotropic-then-
// flattened Gaussian per surface sample, with colour from the baked texture and
// opacity from TSDF confidence. This produces a .ply that loads directly in
// SuperSplat / gsplat viewers and is a good initialisation for refinement.

#include <cstdint>
#include <string>
#include <vector>

#include "mscan/keyframe.h"
#include "mscan/mesh.h"
#include "mscan/texture.h"

namespace mscan {

struct SplatOptions {
    float scaleMetres = 0.012f;  // base Gaussian radius
    float opacity = 0.92f;
    bool sampleTexture = true;   // use atlas colour when available
    uint32_t seed = 0xBADC0DEu;
};

// Generates the binary payload of a 3DGS .ply:
//   x y z | nx ny nz | f_dc_0..2 (SH DC term) | opacity | scale_0..2 | rot_0..3
std::vector<uint8_t> buildSplatPly(const Mesh& mesh, const Texture& texture,
                                   const SplatOptions& options = {});

bool writeSplatPly(const Mesh& mesh, const Texture& texture, const std::string& path,
                   const SplatOptions& options = {});

}  // namespace mscan
