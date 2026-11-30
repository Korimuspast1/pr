#include "mscan/texture.h"

#include <cstdio>
#include <cstring>
#include <fstream>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "Texture";

// ---------------------------------------------------------------------------
// PNG writer (encoder only). Uses zlib "stored" (uncompressed) deflate blocks,
// which every PNG decoder accepts. Optional upstream deflate can compress later.
// ---------------------------------------------------------------------------

uint32_t crc32Table[256];
bool crcTableReady = false;

void ensureCrcTable() {
    if (crcTableReady) return;
    for (uint32_t n = 0; n < 256; ++n) {
        uint32_t c = n;
        for (int k = 0; k < 8; ++k) {
            c = (c & 1u) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
        }
        crc32Table[n] = c;
    }
    crcTableReady = true;
}

uint32_t crc32(const uint8_t* data, size_t len, uint32_t seed = 0) {
    ensureCrcTable();
    uint32_t c = 0xFFFFFFFFu ^ seed;
    for (size_t i = 0; i < len; ++i) {
        c = crc32Table[(c ^ data[i]) & 0xFFu] ^ (c >> 8);
    }
    return c ^ 0xFFFFFFFFu;
}

void pushU32BE(std::vector<uint8_t>& out, uint32_t v) {
    out.push_back(static_cast<uint8_t>((v >> 24) & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 16) & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 8) & 0xFF));
    out.push_back(static_cast<uint8_t>(v & 0xFF));
}

void pushChunk(std::vector<uint8_t>& out, const char type[4],
               const std::vector<uint8_t>& data) {
    pushU32BE(out, static_cast<uint32_t>(data.size()));
    const size_t typeStart = out.size();
    out.insert(out.end(), type, type + 4);
    out.insert(out.end(), data.begin(), data.end());
    const uint32_t crc = crc32(out.data() + typeStart, 4 + data.size());
    pushU32BE(out, crc);
}

}  // namespace

void Texture::allocate(int w, int h, uint32_t fillColor) {
    width = w;
    height = h;
    rgba.assign(static_cast<size_t>(w) * static_cast<size_t>(h) * 4u, 0);
    const uint8_t r = static_cast<uint8_t>((fillColor >> 24) & 0xFF);
    const uint8_t g = static_cast<uint8_t>((fillColor >> 16) & 0xFF);
    const uint8_t b = static_cast<uint8_t>((fillColor >> 8) & 0xFF);
    const uint8_t a = static_cast<uint8_t>(fillColor & 0xFF);
    for (size_t i = 0; i < rgba.size(); i += 4) {
        rgba[i + 0] = r;
        rgba[i + 1] = g;
        rgba[i + 2] = b;
        rgba[i + 3] = a;
    }
}

bool Texture::writePng(const std::string& path) const {
    if (!valid()) {
        MSCAN_LOG_ERROR(kTag, "writePng: texture is not allocated (%dx%d)", width, height);
        return false;
    }

    // Raw scanlines: filter byte 0 + RGBA row.
    std::vector<uint8_t> raw;
    raw.reserve(static_cast<size_t>(height) * (static_cast<size_t>(width) * 4u + 1u));
    for (int y = 0; y < height; ++y) {
        raw.push_back(0);
        const uint8_t* row = rgba.data() + static_cast<size_t>(y) * width * 4u;
        raw.insert(raw.end(), row, row + static_cast<size_t>(width) * 4u);
    }

    // zlib stream with stored deflate blocks (max 65535 bytes each).
    std::vector<uint8_t> z;
    z.reserve(raw.size() + raw.size() / 65535 * 5 + 16);
    z.push_back(0x78);  // CMF: deflate, 32K window
    z.push_back(0x01);  // FLG: no dict, fastest
    size_t offset = 0;
    while (offset < raw.size() || raw.empty()) {
        const size_t blockLen = std::min<size_t>(65535, raw.size() - offset);
        const bool finalBlock = (offset + blockLen) >= raw.size();
        z.push_back(finalBlock ? 0x01 : 0x00);
        z.push_back(static_cast<uint8_t>(blockLen & 0xFF));
        z.push_back(static_cast<uint8_t>((blockLen >> 8) & 0xFF));
        z.push_back(static_cast<uint8_t>(~blockLen & 0xFF));
        z.push_back(static_cast<uint8_t>((~blockLen >> 8) & 0xFF));
        z.insert(z.end(), raw.begin() + static_cast<long>(offset),
                 raw.begin() + static_cast<long>(offset + blockLen));
        offset += blockLen;
        if (raw.empty()) break;
    }
    // Adler-32 over the uncompressed data.
    uint32_t a = 1, b = 0;
    for (uint8_t byte : raw) {
        a = (a + byte) % 65521u;
        b = (b + a) % 65521u;
    }
    pushU32BE(z, (b << 16) | a);

    std::vector<uint8_t> png;
    png.reserve(z.size() + 128);
    const uint8_t signature[8] = {0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    png.insert(png.end(), signature, signature + 8);

    std::vector<uint8_t> ihdr;
    pushU32BE(ihdr, static_cast<uint32_t>(width));
    pushU32BE(ihdr, static_cast<uint32_t>(height));
    ihdr.push_back(8);  // bit depth
    ihdr.push_back(6);  // colour type RGBA
    ihdr.push_back(0);  // compression
    ihdr.push_back(0);  // filter
    ihdr.push_back(0);  // interlace
    pushChunk(png, "IHDR", ihdr);

    std::vector<uint8_t> idat = std::move(z);
    // A single IDAT is fine; chunk length is 32-bit.
    pushChunk(png, "IDAT", idat);
    pushChunk(png, "IEND", {});

    std::ofstream out(path, std::ios::binary);
    if (!out) {
        MSCAN_LOG_ERROR(kTag, "cannot open %s for writing", path.c_str());
        return false;
    }
    out.write(reinterpret_cast<const char*>(png.data()),
              static_cast<std::streamsize>(png.size()));
    return static_cast<bool>(out);
}

bool Texture::writePpm(const std::string& path) const {
    if (!valid()) return false;
    std::ofstream out(path, std::ios::binary);
    if (!out) return false;
    out << "P6\n" << width << ' ' << height << "\n255\n";
    std::vector<uint8_t> rgb(static_cast<size_t>(width) * height * 3);
    for (size_t i = 0, j = 0; i < rgba.size(); i += 4, j += 3) {
        rgb[j + 0] = rgba[i + 0];
        rgb[j + 1] = rgba[i + 1];
        rgb[j + 2] = rgba[i + 2];
    }
    out.write(reinterpret_cast<const char*>(rgb.data()),
              static_cast<std::streamsize>(rgb.size()));
    return static_cast<bool>(out);
}

}  // namespace mscan
