#include <algorithm>
#include <cstdint>
#include <vector>

#include "mscan/texture.h"
#include "mscan/texture_baker.h"

namespace mscan {
namespace {

// Separable box blur over RGB; alpha is preserved.
void blurHorizontal(Texture& texture, int radius, std::vector<uint8_t>& scratch) {
    const int w = texture.width;
    const int h = texture.height;
    scratch.assign(static_cast<size_t>(w) * h * 4, 0);
    const int window = 2 * radius + 1;
    for (int y = 0; y < h; ++y) {
        long sum[3] = {0, 0, 0};
        // Prime the window.
        for (int x = -radius; x <= radius; ++x) {
            const int cx = clampi(x, 0, w - 1);
            const uint8_t* p = &texture.rgba[(static_cast<size_t>(y) * w + cx) * 4];
            sum[0] += p[0];
            sum[1] += p[1];
            sum[2] += p[2];
        }
        for (int x = 0; x < w; ++x) {
            uint8_t* dst = &scratch[(static_cast<size_t>(y) * w + x) * 4];
            dst[0] = static_cast<uint8_t>(sum[0] / window);
            dst[1] = static_cast<uint8_t>(sum[1] / window);
            dst[2] = static_cast<uint8_t>(sum[2] / window);
            dst[3] = texture.rgba[(static_cast<size_t>(y) * w + x) * 4 + 3];
            const int addX = clampi(x + radius + 1, 0, w - 1);
            const int subX = clampi(x - radius, 0, w - 1);
            const uint8_t* add = &texture.rgba[(static_cast<size_t>(y) * w + addX) * 4];
            const uint8_t* sub = &texture.rgba[(static_cast<size_t>(y) * w + subX) * 4];
            sum[0] += add[0] - sub[0];
            sum[1] += add[1] - sub[1];
            sum[2] += add[2] - sub[2];
        }
    }
}

void blurVertical(const std::vector<uint8_t>& src, Texture& texture, int radius) {
    const int w = texture.width;
    const int h = texture.height;
    const int window = 2 * radius + 1;
    for (int x = 0; x < w; ++x) {
        long sum[3] = {0, 0, 0};
        for (int y = -radius; y <= radius; ++y) {
            const int cy = clampi(y, 0, h - 1);
            const uint8_t* p = &src[(static_cast<size_t>(cy) * w + x) * 4];
            sum[0] += p[0];
            sum[1] += p[1];
            sum[2] += p[2];
        }
        for (int y = 0; y < h; ++y) {
            uint8_t* dst = &texture.rgba[(static_cast<size_t>(y) * w + x) * 4];
            dst[0] = static_cast<uint8_t>(sum[0] / window);
            dst[1] = static_cast<uint8_t>(sum[1] / window);
            dst[2] = static_cast<uint8_t>(sum[2] / window);
            dst[3] = 255;
            const int addY = clampi(y + radius + 1, 0, h - 1);
            const int subY = clampi(y - radius, 0, h - 1);
            const uint8_t* add = &src[(static_cast<size_t>(addY) * w + x) * 4];
            const uint8_t* sub = &src[(static_cast<size_t>(subY) * w + x) * 4];
            sum[0] += add[0] - sub[0];
            sum[1] += add[1] - sub[1];
            sum[2] += add[2] - sub[2];
        }
    }
}

}  // namespace

void boxBlurRGBA(Texture& texture, int radius) {
    if (!texture.valid() || radius <= 0) return;
    radius = std::min(radius, 16);
    std::vector<uint8_t> scratch;
    blurHorizontal(texture, radius, scratch);
    blurVertical(scratch, texture, radius);
}

void applyGain(Texture& texture, float gain) {
    if (!texture.valid()) return;
    for (size_t i = 0; i < texture.rgba.size(); i += 4) {
        for (int c = 0; c < 3; ++c) {
            texture.rgba[i + c] = static_cast<uint8_t>(
                clampf(static_cast<float>(texture.rgba[i + c]) * gain, 0.f, 255.f));
        }
    }
}

void dilateTexture(Texture& texture, int radius) {
    if (!texture.valid() || radius <= 0) return;
    // Simple ink-bleed: copy from the nearest valid neighbour (alpha is used as
    // the validity mask). Scanned gutters are typically 1-3 texels wide.
    Texture copy = texture;
    const int w = texture.width;
    const int h = texture.height;
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const size_t idx = (static_cast<size_t>(y) * w + x) * 4;
            if (copy.rgba[idx + 3] != 0) continue;
            long sum[3] = {0, 0, 0};
            int hits = 0;
            for (int dy = -radius; dy <= radius; ++dy) {
                for (int dx = -radius; dx <= radius; ++dx) {
                    const int sx = clampi(x + dx, 0, w - 1);
                    const int sy = clampi(y + dy, 0, h - 1);
                    const size_t sidx = (static_cast<size_t>(sy) * w + sx) * 4;
                    if (copy.rgba[sidx + 3] == 0) continue;
                    sum[0] += copy.rgba[sidx + 0];
                    sum[1] += copy.rgba[sidx + 1];
                    sum[2] += copy.rgba[sidx + 2];
                    ++hits;
                }
            }
            if (hits > 0) {
                texture.rgba[idx + 0] = static_cast<uint8_t>(sum[0] / hits);
                texture.rgba[idx + 1] = static_cast<uint8_t>(sum[1] / hits);
                texture.rgba[idx + 2] = static_cast<uint8_t>(sum[2] / hits);
                texture.rgba[idx + 3] = 255;
            }
        }
    }
}

}  // namespace mscan
