#pragma once
// Texture baking: projects captured keyframes onto the atlas-unwrapped mesh.
//
// Pipeline (Module B.2 "UV Unwrapping and Texture Baking"):
//   1. the atlas is pre-filled with the TSDF voxel colours (always available),
//   2. every triangle picks its best-scoring keyframes (angle + distance),
//   3. per-texel barycentric sampling pulls high-resolution RGB,
//   4. gutters are dilated, exposure is normalised across keyframes.

#include <cstdint>
#include <vector>

#include "mscan/keyframe.h"
#include "mscan/mesh.h"
#include "mscan/texture.h"
#include "mscan/uv_atlas.h"

namespace mscan {

struct BakeOptions {
    int maxKeyframesPerTriangle = 3;
    bool exposureCompensation = true;
    bool useVoxelColorsBase = true;
    int gutterDilation = 2;
    float minFacingCosine = 0.05f;  // reject grazing views
};

struct BakeStats {
    size_t texelsTotal = 0;
    size_t texelsFromKeyframes = 0;
    size_t trianglesBaked = 0;
    size_t keyframesUsed = 0;
    float coverage = 0.f;
    float seconds = 0.f;
};

BakeStats bakeTextureAtlas(const Mesh& mesh, const AtlasLayout& layout,
                           const std::vector<Keyframe>& keyframes, Texture& out,
                           const BakeOptions& options = {});

// Relative brightness of an RGBA buffer in linear-ish space; used for exposure
// compensation between keyframes captured with different AE states.
float estimateExposure(const uint8_t* rgba, size_t pixelCount);

// Generic helpers (see box_blur.cpp).
void boxBlurRGBA(Texture& texture, int radius);
void applyGain(Texture& texture, float gain);
void dilateTexture(Texture& texture, int radius);

}  // namespace mscan
