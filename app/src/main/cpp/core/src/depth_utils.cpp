#include "mscan/depth_utils.h"

#include <algorithm>
#include <cmath>
#include <vector>

namespace mscan {
namespace {

inline float gaussian(float d2, float sigma) {
    return std::exp(-d2 / (2.f * sigma * sigma));
}

}  // namespace

void bilateralFilterDepth(const float* in, int width, int height, float* out, int radius,
                          float sigmaSpace, float sigmaRange) {
    if (in == nullptr || out == nullptr || width <= 0 || height <= 0) return;
    const float spaceCoeff = 1.f / (2.f * sigmaSpace * sigmaSpace);
    const float rangeCoeff = 1.f / (2.f * sigmaRange * sigmaRange);

    // Precompute spatial weights.
    const int diameter = 2 * radius + 1;
    std::vector<float> spatial(static_cast<size_t>(diameter) * diameter);
    for (int dy = -radius; dy <= radius; ++dy) {
        for (int dx = -radius; dx <= radius; ++dx) {
            spatial[static_cast<size_t>(dy + radius) * diameter + (dx + radius)] =
                std::exp(-(dx * dx + dy * dy) * spaceCoeff);
        }
    }

    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const float center = in[y * width + x];
            if (center <= 0.f) {
                out[y * width + x] = 0.f;
                continue;
            }
            float sum = 0.f;
            float weightSum = 0.f;
            for (int dy = -radius; dy <= radius; ++dy) {
                const int yy = y + dy;
                if (yy < 0 || yy >= height) continue;
                for (int dx = -radius; dx <= radius; ++dx) {
                    const int xx = x + dx;
                    if (xx < 0 || xx >= width) continue;
                    const float value = in[yy * width + xx];
                    if (value <= 0.f) continue;
                    const float diff = value - center;
                    const float w = spatial[static_cast<size_t>(dy + radius) * diameter +
                                            (dx + radius)] *
                                    std::exp(-diff * diff * rangeCoeff);
                    sum += value * w;
                    weightSum += w;
                }
            }
            out[y * width + x] = weightSum > 0.f ? sum / weightSum : center;
        }
    }
}

void medianFilterDepth(const float* in, int width, int height, float* out, int radius) {
    if (in == nullptr || out == nullptr || width <= 0 || height <= 0) return;
    std::vector<float> window;
    window.reserve(static_cast<size_t>((2 * radius + 1) * (2 * radius + 1)));
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            window.clear();
            for (int dy = -radius; dy <= radius; ++dy) {
                const int yy = y + dy;
                if (yy < 0 || yy >= height) continue;
                for (int dx = -radius; dx <= radius; ++dx) {
                    const int xx = x + dx;
                    if (xx < 0 || xx >= width) continue;
                    const float v = in[yy * width + xx];
                    if (v > 0.f) window.push_back(v);
                }
            }
            if (window.empty()) {
                out[y * width + x] = 0.f;
                continue;
            }
            const size_t mid = window.size() / 2;
            std::nth_element(window.begin(), window.begin() + static_cast<long>(mid), window.end());
            out[y * width + x] = window[mid];
        }
    }
}

void depth16ToFloat(const uint16_t* in, size_t count, float* out, float millimetreScale) {
    for (size_t i = 0; i < count; ++i) {
        out[i] = in[i] == 0 ? 0.f : static_cast<float>(in[i]) * millimetreScale;
    }
}

void depthToPointCloud(const DepthFrame& frame, PointCloud& out, int pixelStride, bool colorize,
                       const ColorFrame* color) {
    out.clear();
    if (frame.depth == nullptr || !frame.intrinsics.valid()) return;
    pixelStride = std::max(1, pixelStride);
    const Intrinsics& k = frame.intrinsics;
    const Vec3 cameraCenter = frame.pose.cameraCenter();
    const size_t estimate = static_cast<size_t>(frame.width / pixelStride) *
                            static_cast<size_t>(frame.height / pixelStride);
    out.reserve(estimate);

    const bool hasColor = colorize && color != nullptr && color->rgba != nullptr &&
                          color->intrinsics.valid();
    const float cScaleX = hasColor ? static_cast<float>(color->width) / frame.width : 1.f;
    const float cScaleY = hasColor ? static_cast<float>(color->height) / frame.height : 1.f;

    for (int y = 0; y < frame.height; y += pixelStride) {
        for (int x = 0; x < frame.width; x += pixelStride) {
            const float d = frame.depth[y * frame.width + x];
            if (d <= frame.intrinsics.fx * 0.f + 0.05f) continue;
            const Vec3 pc((static_cast<float>(x) - k.cx) * d / k.fx,
                          (static_cast<float>(y) - k.cy) * d / k.fy, d);
            const Vec3 world = frame.pose.transformPoint(pc);
            Vec3 c(0.85f, 0.95f, 1.f);
            if (hasColor) {
                const int cx = static_cast<int>(static_cast<float>(x) * cScaleX);
                const int cy = static_cast<int>(static_cast<float>(y) * cScaleY);
                const int ccx = clampi(cx, 0, color->width - 1);
                const int ccy = clampi(cy, 0, color->height - 1);
                const uint8_t* px = color->rgba + (static_cast<size_t>(ccy) * color->width + ccx) * 4;
                c = Vec3(px[0] / 255.f, px[1] / 255.f, px[2] / 255.f);
            }
            out.push(world, c, cameraCenter);
        }
    }
}

bool depthPixelNormal(const DepthFrame& frame, int x, int y, Vec3& normal) {
    if (frame.depth == nullptr || x <= 0 || y <= 0 || x >= frame.width - 1 ||
        y >= frame.height - 1) {
        return false;
    }
    const Intrinsics& k = frame.intrinsics;
    const auto lift = [&](int px, int py) {
        const float d = frame.depth[py * frame.width + px];
        if (d <= 0.f) return Vec3(0.f);
        return Vec3((static_cast<float>(px) - k.cx) * d / k.fx,
                    (static_cast<float>(py) - k.cy) * d / k.fy, d);
    };
    const Vec3 center = lift(x, y);
    const Vec3 left = lift(x - 1, y);
    const Vec3 right = lift(x + 1, y);
    const Vec3 up = lift(x, y - 1);
    const Vec3 down = lift(x, y + 1);
    if (center.lengthSquared() < 1e-8f) return false;
    if (left.lengthSquared() < 1e-8f || right.lengthSquared() < 1e-8f ||
        up.lengthSquared() < 1e-8f || down.lengthSquared() < 1e-8f) {
        return false;
    }
    const Vec3 dx = right - left;
    const Vec3 dy = down - up;
    normal = cross(dx, dy).normalized();
    if (normal.lengthSquared() < 0.5f) return false;
    // Face the camera.
    if (dot(normal, center) > 0.f) normal = -normal;
    return true;
}

}  // namespace mscan
