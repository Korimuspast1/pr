#include "mscan/texture_baker.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <limits>
#include <vector>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "TextureBaker";

struct Candidate {
    int keyframe = -1;
    float score = -1.f;
};

inline void sampleBilinearRgba(const uint8_t* rgba, int w, int h, float u, float v,
                               uint8_t* out) {
    if (u < 0.f || v < 0.f || u > static_cast<float>(w - 1) || v > static_cast<float>(h - 1)) {
        out[0] = out[1] = out[2] = 0;
        out[3] = 0;
        return;
    }
    const int x0 = static_cast<int>(u);
    const int y0 = static_cast<int>(v);
    const int x1 = std::min(x0 + 1, w - 1);
    const int y1 = std::min(y0 + 1, h - 1);
    const float tx = u - static_cast<float>(x0);
    const float ty = v - static_cast<float>(y0);
    const uint8_t* p00 = rgba + (static_cast<size_t>(y0) * w + x0) * 4;
    const uint8_t* p10 = rgba + (static_cast<size_t>(y0) * w + x1) * 4;
    const uint8_t* p01 = rgba + (static_cast<size_t>(y1) * w + x0) * 4;
    const uint8_t* p11 = rgba + (static_cast<size_t>(y1) * w + x1) * 4;
    for (int c = 0; c < 3; ++c) {
        const float top = p00[c] * (1.f - tx) + p10[c] * tx;
        const float bottom = p01[c] * (1.f - tx) + p11[c] * tx;
        out[c] = static_cast<uint8_t>(clampf(top * (1.f - ty) + bottom * ty, 0.f, 255.f));
    }
    out[3] = 255;
}

}  // namespace

float estimateExposure(const uint8_t* rgba, size_t pixelCount) {
    if (rgba == nullptr || pixelCount == 0) return 1.f;
    // Perceptual luminance (Rec.709) over a sparse sample.
    const size_t stride = std::max<size_t>(1, pixelCount / 4096);
    double sum = 0.0;
    size_t count = 0;
    for (size_t i = 0; i < pixelCount; i += stride) {
        const uint8_t* p = rgba + i * 4;
        sum += 0.2126 * p[0] + 0.7152 * p[1] + 0.0722 * p[2];
        ++count;
    }
    const double mean = sum / static_cast<double>(count);
    return static_cast<float>(std::max(1.0, mean) / 128.0);
}

BakeStats bakeTextureAtlas(const Mesh& mesh, const AtlasLayout& layout,
                           const std::vector<Keyframe>& keyframes, Texture& out,
                           const BakeOptions& options) {
    BakeStats stats;
    const auto start = std::chrono::steady_clock::now();
    if (mesh.empty() || !layout.valid()) {
        MSCAN_LOG_WARN(kTag, "bake skipped (empty mesh or invalid atlas)");
        return stats;
    }

    const int size = layout.textureSize;
    out.allocate(size, size, 0x202020FFu);
    stats.texelsTotal = static_cast<size_t>(size) * size;

    const bool hasColors = mesh.hasColors();
    const uint32_t triangleCount = static_cast<uint32_t>(mesh.triangleCount());

    // ---- Pass 1: voxel-colour base so no texel is ever black ----------------
    if (options.useVoxelColorsBase && hasColors) {
        for (uint32_t t = 0; t < triangleCount; ++t) {
            const int originX = layout.cellX(t) + layout.padding;
            const int originY = layout.cellY(t) + layout.padding;
            const int drawSize = layout.cellSize - 2 * layout.padding;
            (void)originX;
            (void)originY;
            const uint32_t i0 = mesh.indices[static_cast<size_t>(t) * 3];
            const uint32_t i1 = mesh.indices[static_cast<size_t>(t) * 3 + 1];
            const uint32_t i2 = mesh.indices[static_cast<size_t>(t) * 3 + 2];
            const Vec3 c0 = mesh.colors[i0], c1 = mesh.colors[i1], c2 = mesh.colors[i2];
            for (int y = 0; y < drawSize; ++y) {
                for (int x = 0; x < drawSize; ++x) {
                    const float fx = (static_cast<float>(x) + 0.5f) / static_cast<float>(drawSize);
                    const float fy = (static_cast<float>(y) + 0.5f) / static_cast<float>(drawSize);
                    // Barycentric for the canonical slot triangle.
                    float w0, w1, w2;
                    if (fy < 0.5f) {
                        w0 = 1.f - 2.f * fy;
                        w1 = 0.f;
                        w2 = 2.f * fy;
                        w0 *= 1.f - fx;
                        w2 *= 1.f - fx;
                        w1 = fx;
                    } else {
                        w1 = 2.f * fy - 1.f;
                        w0 = (1.f - w1) * (1.f - fx);
                        w2 = (1.f - w1) * fx;
                    }
                    const Vec3 c = c0 * w0 + c1 * w1 + c2 * w2;
                    out.setPixel(originX + x, originY + y,
                                 static_cast<uint8_t>(clampf(c.x, 0.f, 1.f) * 255.f),
                                 static_cast<uint8_t>(clampf(c.y, 0.f, 1.f) * 255.f),
                                 static_cast<uint8_t>(clampf(c.z, 0.f, 1.f) * 255.f));
                }
            }
        }
    }

    // ---- Pass 2: keyframe projection ---------------------------------------
    const size_t kfCount = keyframes.size();
    size_t usedKeyframes = 0;
    std::vector<bool> keyframeUsed(kfCount, false);
    std::vector<Candidate> candidates;
    candidates.reserve(kfCount);

    for (uint32_t t = 0; t < triangleCount; ++t) {
        const int drawSize = layout.cellSize - 2 * layout.padding;

        const uint32_t idx[3] = {mesh.indices[static_cast<size_t>(t) * 3],
                                 mesh.indices[static_cast<size_t>(t) * 3 + 1],
                                 mesh.indices[static_cast<size_t>(t) * 3 + 2]};
        const Vec3 p[3] = {mesh.positions[idx[0]], mesh.positions[idx[1]], mesh.positions[idx[2]]};
        Vec3 normal = cross(p[1] - p[0], p[2] - p[0]).normalized();
        if (normal.lengthSquared() < 0.5f) continue;
        const Vec3 centroid = (p[0] + p[1] + p[2]) / 3.f;

        // ---- keyframe scoring ----
        candidates.clear();
        for (size_t k = 0; k < kfCount; ++k) {
            const Keyframe& kf = keyframes[k];
            if (!kf.loaded && kf.rgba.empty()) continue;
            const Vec3 toCamera = kf.pose.translation - centroid;
            const float dist = toCamera.length();
            if (dist < 0.05f || dist > 7.f) continue;
            const Vec3 viewDir = toCamera / dist;
            const float facing = dot(normal, viewDir);
            if (facing < options.minFacingCosine) continue;

            // All three vertices must project inside the image.
            bool inside = true;
            for (int v = 0; v < 3 && inside; ++v) {
                const Vec3 pc = kf.pose.toCamera(p[v]);
                if (pc.z <= 0.05f) {
                    inside = false;
                    break;
                }
                const float u = kf.intrinsics.fx * pc.x / pc.z + kf.intrinsics.cx;
                const float w = kf.intrinsics.fy * pc.y / pc.z + kf.intrinsics.cy;
                if (u < 0.f || w < 0.f || u > static_cast<float>(kf.width - 1) ||
                    w > static_cast<float>(kf.height - 1)) {
                    inside = false;
                }
            }
            if (!inside) continue;

            // Prefer centred, close, front-facing views.
            const Vec3 pc = kf.pose.toCamera(centroid);
            const float u = kf.intrinsics.fx * pc.x / pc.z + kf.intrinsics.cx;
            const float w = kf.intrinsics.fy * pc.y / pc.z + kf.intrinsics.cy;
            const float du = (u - kf.intrinsics.cx) / std::max(1.f, static_cast<float>(kf.width));
            const float dv = (w - kf.intrinsics.cy) / std::max(1.f, static_cast<float>(kf.height));
            const float centrality = 1.f - clampf(std::sqrt(du * du + dv * dv) * 2.f, 0.f, 1.f);
            const float score = facing * centrality / std::max(0.2f, dist);
            candidates.push_back(Candidate{static_cast<int>(k), score});
        }

        if (candidates.empty()) {
            ++stats.trianglesBaked;  // base colour only
            continue;
        }
        const size_t keep = std::min<size_t>(
            candidates.size(), static_cast<size_t>(options.maxKeyframesPerTriangle));
        std::partial_sort(candidates.begin(), candidates.begin() + static_cast<long>(keep),
                          candidates.end(),
                          [](const Candidate& a, const Candidate& b) {
                              return a.score > b.score;
                          });

        // Slot UV mapping (mirror of uv_atlas.cpp).
        const float invW = 1.f / static_cast<float>(size);
        const int drawable = drawSize;
        const float uvX[3] = {
            static_cast<float>(layout.cellX(t) + layout.padding + 1) * invW,
            static_cast<float>(layout.cellX(t) + layout.padding + drawable - 1) * invW,
            static_cast<float>(layout.cellX(t) + layout.padding + drawable / 2) * invW};
        const float uvY[3] = {
            1.f - static_cast<float>(layout.cellY(t) + layout.padding + drawable - 1) * invW,
            1.f - static_cast<float>(layout.cellY(t) + layout.padding + drawable - 1) * invW,
            1.f - static_cast<float>(layout.cellY(t) + layout.padding + 1) * invW};

        // Texel-space coordinates of the slot triangle.
        float tx[3], ty[3];
        for (int v = 0; v < 3; ++v) {
            tx[v] = uvX[v] * static_cast<float>(size);
            ty[v] = (1.f - uvY[v]) * static_cast<float>(size);
        }
        const float area = (tx[1] - tx[0]) * (ty[2] - ty[0]) - (tx[2] - tx[0]) * (ty[1] - ty[0]);
        if (std::abs(area) < 1e-6f) continue;
        const float invArea = 1.f / area;

        const int minX = static_cast<int>(std::floor(std::min({tx[0], tx[1], tx[2]})));
        const int maxX = static_cast<int>(std::ceil(std::max({tx[0], tx[1], tx[2]})));
        const int minY = static_cast<int>(std::floor(std::min({ty[0], ty[1], ty[2]})));
        const int maxY = static_cast<int>(std::ceil(std::max({ty[0], ty[1], ty[2]})));

        size_t bakedTexels = 0;
        for (int y = minY; y <= maxY; ++y) {
            for (int x = minX; x <= maxX; ++x) {
                if (x < 0 || y < 0 || x >= size || y >= size) continue;
                const float px = static_cast<float>(x) + 0.5f;
                const float py = static_cast<float>(y) + 0.5f;
                float w0 = ((tx[1] - px) * (ty[2] - py) - (tx[2] - px) * (ty[1] - py)) * invArea;
                float w1 = ((tx[2] - px) * (ty[0] - py) - (tx[0] - px) * (ty[2] - py)) * invArea;
                float w2 = 1.f - w0 - w1;
                if (w0 < -0.02f || w1 < -0.02f || w2 < -0.02f) continue;

                const Vec3 world = p[0] * w0 + p[1] * w1 + p[2] * w2;

                // Use the best keyframe that can actually see this surface point.
                uint8_t rgb[4] = {0, 0, 0, 0};
                bool got = false;
                for (size_t c = 0; c < keep && !got; ++c) {
                    const Keyframe& kf = keyframes[static_cast<size_t>(candidates[c].keyframe)];
                    if (kf.rgba.empty() || kf.width < 2 || kf.height < 2) continue;
                    const Vec3 pc = kf.pose.toCamera(world);
                    if (pc.z <= 0.05f) continue;
                    const float u = kf.intrinsics.fx * pc.x / pc.z + kf.intrinsics.cx;
                    const float v = kf.intrinsics.fy * pc.y / pc.z + kf.intrinsics.cy;
                    if (u < 1.f || v < 1.f || u > static_cast<float>(kf.width - 2) ||
                        v > static_cast<float>(kf.height - 2)) {
                        continue;
                    }
                    sampleBilinearRgba(kf.rgba.data(), kf.width, kf.height, u, v, rgb);
                    if (rgb[3] == 0) continue;
                    got = true;
                    keyframeUsed[static_cast<size_t>(candidates[c].keyframe)] = true;
                }
                if (!got) continue;

                float gain = 1.f;
                if (options.exposureCompensation) {
                    const Keyframe& kf = keyframes[static_cast<size_t>(candidates[0].keyframe)];
                    gain = kf.exposure > 0.01f ? 1.f / kf.exposure : 1.f;
                    gain = clampf(gain, 0.25f, 4.f);
                }
                out.setPixel(x, y,
                             static_cast<uint8_t>(clampf(rgb[0] * gain, 0.f, 255.f)),
                             static_cast<uint8_t>(clampf(rgb[1] * gain, 0.f, 255.f)),
                             static_cast<uint8_t>(clampf(rgb[2] * gain, 0.f, 255.f)));
                ++bakedTexels;
            }
        }
        if (bakedTexels > 0) {
            ++stats.trianglesBaked;
            stats.texelsFromKeyframes += bakedTexels;
        }
    }

    if (options.gutterDilation > 0) dilateTexture(out, options.gutterDilation);

    for (size_t i = 0; i < keyframeUsed.size(); ++i) {
        if (keyframeUsed[i]) ++usedKeyframes;
    }
    stats.keyframesUsed = usedKeyframes;
    stats.coverage = stats.texelsTotal > 0
                         ? static_cast<float>(stats.texelsFromKeyframes) /
                               static_cast<float>(stats.texelsTotal)
                         : 0.f;
    stats.seconds = std::chrono::duration<float>(std::chrono::steady_clock::now() - start).count();
    MSCAN_LOG_INFO(kTag, "baked %zu/%zu texels (%.1f%%) from %zu/%zu keyframes in %.2fs",
                   stats.texelsFromKeyframes, stats.texelsTotal, stats.coverage * 100.f,
                   usedKeyframes, kfCount, stats.seconds);
    return stats;
}

}  // namespace mscan
