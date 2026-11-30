#pragma once
// CPU RGBA8 texture and ASCII PNM/PNG writing helper.

#include <cstdint>
#include <string>
#include <vector>

namespace mscan {

struct Texture {
    int width = 0;
    int height = 0;
    std::vector<uint8_t> rgba;  // RGBA8, row-major, top-down

    bool valid() const {
        return width > 0 && height > 0 &&
               rgba.size() == static_cast<size_t>(width) * static_cast<size_t>(height) * 4u;
    }

    void allocate(int w, int h, uint32_t fillColor = 0x000000ffu);

    void setPixel(int x, int y, uint8_t r, uint8_t g, uint8_t b, uint8_t a = 255) {
        if (x < 0 || y < 0 || x >= width || y >= height) return;
        const size_t i = (static_cast<size_t>(y) * width + x) * 4;
        rgba[i + 0] = r;
        rgba[i + 1] = g;
        rgba[i + 2] = b;
        rgba[i + 3] = a;
    }

    void getPixel(int x, int y, uint8_t* out) const {
        if (x < 0 || y < 0 || x >= width || y >= height) {
            out[0] = out[1] = out[2] = 0;
            out[3] = 255;
            return;
        }
        const size_t i = (static_cast<size_t>(y) * width + x) * 4;
        out[0] = rgba[i + 0];
        out[1] = rgba[i + 1];
        out[2] = rgba[i + 2];
        out[3] = rgba[i + 3];
    }

    // Writes a fully-featured PNG (zlib "stored" deflate blocks — valid for all
    // decoders, no external dependency required).
    bool writePng(const std::string& path) const;

    // Debug helper: binary PPM (fast, dependency-free).
    bool writePpm(const std::string& path) const;
};

}  // namespace mscan
