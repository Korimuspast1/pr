#include "mscan/gltf_writer.h"

#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "GltfWriter";

struct BufferViewInfo {
    uint32_t offset = 0;
    uint32_t length = 0;
    uint32_t target = 0;
};

void appendFloat(std::vector<uint8_t>& out, float v) {
    uint8_t bytes[4];
    std::memcpy(bytes, &v, 4);
    out.insert(out.end(), bytes, bytes + 4);
}

void appendU32(std::vector<uint8_t>& out, uint32_t v) {
    uint8_t bytes[4];
    std::memcpy(bytes, &v, 4);
    out.insert(out.end(), bytes, bytes + 4);
}

void appendU32BE(std::vector<uint8_t>& out, uint32_t v) {
    out.push_back(static_cast<uint8_t>((v >> 24) & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 16) & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 8) & 0xFF));
    out.push_back(static_cast<uint8_t>(v & 0xFF));
}

void align4(std::vector<uint8_t>& out) {
    while ((out.size() & 3u) != 0u) out.push_back(0);
}

std::string jsonQuote(const std::string& value) {
    std::string out;
    out.reserve(value.size() + 2);
    out.push_back('"');
    for (char ch : value) {
        switch (ch) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (static_cast<unsigned char>(ch) < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", ch);
                    out += buf;
                } else {
                    out.push_back(ch);
                }
        }
    }
    out.push_back('"');
    return out;
}

}  // namespace

bool encodePng(const Texture& texture, std::vector<uint8_t>& out) {
    // Texture::writePng writes to disk; reuse it through a temp-free path by
    // writing to an in-memory file is not portable, so we duplicate the tiny
    // encoder core here (kept in sync with texture.cpp).
    out.clear();
    if (!texture.valid()) return false;

    const int width = texture.width;
    const int height = texture.height;
    std::vector<uint8_t> raw;
    raw.reserve(static_cast<size_t>(height) * (static_cast<size_t>(width) * 4u + 1u));
    for (int y = 0; y < height; ++y) {
        raw.push_back(0);
        const uint8_t* row = texture.rgba.data() + static_cast<size_t>(y) * width * 4u;
        raw.insert(raw.end(), row, row + static_cast<size_t>(width) * 4u);
    }

    std::vector<uint8_t> z;
    z.reserve(raw.size() + raw.size() / 65535 * 5 + 16);
    z.push_back(0x78);
    z.push_back(0x01);
    size_t offset = 0;
    do {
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
    } while (offset < raw.size());

    uint32_t a = 1, b = 0;
    for (uint8_t byte : raw) {
        a = (a + byte) % 65521u;
        b = (b + a) % 65521u;
    }
    const uint32_t adler = (b << 16) | a;
    appendU32BE(z, adler);

    static uint32_t crcTable[256];
    static bool ready = false;
    if (!ready) {
        for (uint32_t n = 0; n < 256; ++n) {
            uint32_t c = n;
            for (int k = 0; k < 8; ++k) c = (c & 1u) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
            crcTable[n] = c;
        }
        ready = true;
    }
    const auto crc = [](const uint8_t* data, size_t len) {
        uint32_t c = 0xFFFFFFFFu;
        for (size_t i = 0; i < len; ++i) c = crcTable[(c ^ data[i]) & 0xFFu] ^ (c >> 8);
        return c ^ 0xFFFFFFFFu;
    };
    const auto pushChunk = [&out, &crc](const char type[4], const std::vector<uint8_t>& data) {
        appendU32BE(out, static_cast<uint32_t>(data.size()));
        const size_t start = out.size();
        out.insert(out.end(), type, type + 4);
        out.insert(out.end(), data.begin(), data.end());
        appendU32BE(out, crc(out.data() + start, 4 + data.size()));
    };

    const uint8_t signature[8] = {0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    out.insert(out.end(), signature, signature + 8);
    std::vector<uint8_t> ihdr;
    appendU32BE(ihdr, static_cast<uint32_t>(width));
    appendU32BE(ihdr, static_cast<uint32_t>(height));
    ihdr.push_back(8);
    ihdr.push_back(6);
    ihdr.push_back(0);
    ihdr.push_back(0);
    ihdr.push_back(0);
    pushChunk("IHDR", ihdr);
    pushChunk("IDAT", z);
    pushChunk("IEND", {});
    return true;
}

GltfWriteResult writeGlbToBuffer(const Mesh& mesh, const Texture& baseColor,
                                 std::vector<uint8_t>& out,
                                 const GltfWriteOptions& options) {
    GltfWriteResult result;
    if (mesh.positions.empty() || mesh.indices.size() < 3) {
        result.message = "mesh is empty";
        return result;
    }
    if (mesh.positions.size() > 0xFFFFFFFFull || mesh.indices.size() > 0xFFFFFFFFull) {
        result.message = "mesh exceeds 32-bit index space";
        return result;
    }
    for (uint32_t idx : mesh.indices) {
        if (idx >= mesh.positions.size()) {
            result.message = "index out of range";
            return result;
        }
    }

    const bool hasNormals = mesh.hasNormals();
    const bool hasUvs = mesh.hasUvs() && baseColor.valid();
    const bool hasColors = mesh.hasColors();

    std::vector<uint8_t> bin;
    std::vector<BufferViewInfo> views;
    std::ostringstream accessors;

    const uint32_t vertexCount = static_cast<uint32_t>(mesh.positions.size());

    // POSITION ---------------------------------------------------------------
    align4(bin);
    {
        BufferViewInfo view;
        view.offset = static_cast<uint32_t>(bin.size());
        Vec3 mn = mesh.positions[0];
        Vec3 mx = mesh.positions[0];
        for (const Vec3& p : mesh.positions) {
            appendFloat(bin, p.x);
            appendFloat(bin, p.y);
            appendFloat(bin, p.z);
            mn = vmin(mn, p);
            mx = vmax(mx, p);
        }
        view.length = static_cast<uint32_t>(bin.size()) - view.offset;
        view.target = 34962;
        views.push_back(view);
        char buf[512];
        std::snprintf(buf, sizeof(buf),
                      "{\"bufferView\":%u,\"byteOffset\":0,\"componentType\":5126,\"count\":%u,"
                      "\"type\":\"VEC3\",\"min\":[%.9g,%.9g,%.9g],\"max\":[%.9g,%.9g,%.9g],"
                      "\"name\":\"POSITION\"}",
                      static_cast<unsigned>(views.size() - 1), vertexCount,
                      static_cast<double>(mn.x), static_cast<double>(mn.y),
                      static_cast<double>(mn.z), static_cast<double>(mx.x),
                      static_cast<double>(mx.y), static_cast<double>(mx.z));
        accessors << buf;
    }

    // NORMAL -----------------------------------------------------------------
    if (hasNormals) {
        align4(bin);
        BufferViewInfo view;
        view.offset = static_cast<uint32_t>(bin.size());
        for (const Vec3& n : mesh.normals) {
            appendFloat(bin, n.x);
            appendFloat(bin, n.y);
            appendFloat(bin, n.z);
        }
        view.length = static_cast<uint32_t>(bin.size()) - view.offset;
        view.target = 34962;
        views.push_back(view);
        accessors << ",{\"bufferView\":" << (views.size() - 1)
                  << ",\"componentType\":5126,\"count\":" << vertexCount
                  << ",\"type\":\"VEC3\",\"name\":\"NORMAL\"}";
    }

    // TEXCOORD_0 -------------------------------------------------------------
    if (hasUvs) {
        align4(bin);
        BufferViewInfo view;
        view.offset = static_cast<uint32_t>(bin.size());
        for (const Vec2& uv : mesh.uvs) {
            appendFloat(bin, uv.x);
            appendFloat(bin, uv.y);
        }
        view.length = static_cast<uint32_t>(bin.size()) - view.offset;
        view.target = 34962;
        views.push_back(view);
        accessors << ",{\"bufferView\":" << (views.size() - 1)
                  << ",\"componentType\":5126,\"count\":" << vertexCount
                  << ",\"type\":\"VEC2\",\"name\":\"TEXCOORD_0\"}";
    }

    // COLOR_0 (vertex colours as unsigned short normalized => VEC4) -----------
    if (hasColors) {
        align4(bin);
        BufferViewInfo view;
        view.offset = static_cast<uint32_t>(bin.size());
        for (const Vec3& c : mesh.colors) {
            const uint16_t r = static_cast<uint16_t>(clampf(c.x, 0.f, 1.f) * 65535.f);
            const uint16_t g = static_cast<uint16_t>(clampf(c.y, 0.f, 1.f) * 65535.f);
            const uint16_t b = static_cast<uint16_t>(clampf(c.z, 0.f, 1.f) * 65535.f);
            const uint16_t a = 65535;
            const uint16_t vals[4] = {r, g, b, a};
            for (uint16_t v : vals) {
                const uint8_t bytes[2] = {static_cast<uint8_t>(v & 0xFF),
                                          static_cast<uint8_t>(v >> 8)};
                bin.insert(bin.end(), bytes, bytes + 2);
            }
        }
        view.length = static_cast<uint32_t>(bin.size()) - view.offset;
        view.target = 34962;
        views.push_back(view);
        accessors << ",{\"bufferView\":" << (views.size() - 1)
                  << ",\"componentType\":5123,\"normalized\":true,\"count\":" << vertexCount
                  << ",\"type\":\"VEC4\",\"name\":\"COLOR_0\"}";
    }

    // INDICES ----------------------------------------------------------------
    align4(bin);
    BufferViewInfo indexView;
    indexView.offset = static_cast<uint32_t>(bin.size());
    for (uint32_t idx : mesh.indices) appendU32(bin, idx);
    indexView.length = static_cast<uint32_t>(bin.size()) - indexView.offset;
    indexView.target = 34963;
    views.push_back(indexView);
    accessors << ",{\"bufferView\":" << (views.size() - 1)
              << ",\"componentType\":5125,\"count\":" << mesh.indices.size()
              << ",\"type\":\"SCALAR\"}";

    // IMAGE / texture --------------------------------------------------------
    std::vector<uint8_t> png;
    bool hasImage = hasUvs && encodePng(baseColor, png);
    if (hasImage) {
        align4(bin);
        BufferViewInfo view;
        view.offset = static_cast<uint32_t>(bin.size());
        bin.insert(bin.end(), png.begin(), png.end());
        view.length = static_cast<uint32_t>(bin.size()) - view.offset;
        view.target = 0;
        views.push_back(view);
    }

    // ---- Build JSON --------------------------------------------------------
    std::ostringstream json;
    json << "{\"asset\":{\"version\":\"2.0\",\"generator\":" << jsonQuote(options.generator)
         << "},\"scene\":0,\"scenes\":[{\"nodes\":[0],\"name\":" << jsonQuote(options.assetName)
         << "}],\"nodes\":[{\"mesh\":0,\"name\":" << jsonQuote(options.assetName) << "}],"
         << "\"meshes\":[{\"name\":\"" << "scan_mesh\""
         << ",\"primitives\":[{";

    std::string attributes = "\"POSITION\":0";
    uint32_t nextAccessor = 1;
    if (hasNormals) attributes += ",\"NORMAL\":" + std::to_string(nextAccessor++);
    if (hasUvs) attributes += ",\"TEXCOORD_0\":" + std::to_string(nextAccessor++);
    if (hasColors) attributes += ",\"COLOR_0\":" + std::to_string(nextAccessor++);
    const uint32_t indexAccessor = nextAccessor++;
    json << "\"attributes\":{" << attributes << "},\"indices\":" << indexAccessor
         << ",\"material\":0,\"mode\":4}]}],\"accessors\":[" << accessors.str() << "],";

    json << "\"materials\":[{\"name\":\"scan_pbr\",\"pbrMetallicRoughness\":{"
         << "\"baseColorFactor\":[1,1,1,1],"
         << "\"metallicFactor\":" << options.metallic << ","
         << "\"roughnessFactor\":" << options.roughness;
    if (hasImage) json << ",\"baseColorTexture\":{\"index\":0}";
    json << "}";
    if (options.doubleSided) json << ",\"doubleSided\":true";
    json << "}],";

    if (hasImage) {
        json << "\"textures\":[{\"sampler\":0,\"source\":0}],"
             << "\"samplers\":[{\"magFilter\":9729,\"minFilter\":9987,"
                "\"wrapS\":10497,\"wrapT\":10497}],"
             << "\"images\":[{\"bufferView\":" << (views.size() - 1)
             << ",\"mimeType\":\"image/png\"}],";
    }

    json << "\"buffers\":[{\"byteLength\":" << bin.size() << "}],"
         << "\"bufferViews\":[";
    for (size_t i = 0; i < views.size(); ++i) {
        if (i > 0) json << ",";
        json << "{\"buffer\":" << 0 << ",\"byteOffset\":" << views[i].offset
             << ",\"byteLength\":" << views[i].length;
        if (views[i].target != 0) json << ",\"target\":" << views[i].target;
        json << "}";
    }
    json << "]}";

    std::string jsonStr = json.str();
    // glTF JSON chunks must be 4-byte aligned and space padded.
    while ((jsonStr.size() & 3u) != 0u) jsonStr.push_back(' ');

    align4(bin);

    const uint32_t totalSize =
        static_cast<uint32_t>(12 + 8 + jsonStr.size() + 8 + bin.size());
    out.clear();
    out.reserve(totalSize);
    // GLB header
    appendU32(out, 0x46546C67u);  // 'glTF'
    appendU32(out, 2u);
    appendU32(out, totalSize);
    // JSON chunk
    appendU32(out, static_cast<uint32_t>(jsonStr.size()));
    appendU32(out, 0x4E4F534Au);  // 'JSON'
    out.insert(out.end(), jsonStr.begin(), jsonStr.end());
    // BIN chunk
    appendU32(out, static_cast<uint32_t>(bin.size()));
    appendU32(out, 0x004E4942u);  // 'BIN\0'
    out.insert(out.end(), bin.begin(), bin.end());

    result.success = true;
    result.bytes = out.size();
    result.message = hasImage ? "ok (textured)" : "ok (untextured)";
    return result;
}

GltfWriteResult writeGlb(const Mesh& mesh, const Texture& baseColor, const std::string& path,
                         const GltfWriteOptions& options) {
    std::vector<uint8_t> buffer;
    GltfWriteResult result = writeGlbToBuffer(mesh, baseColor, buffer, options);
    if (!result.success) return result;

    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out) {
        result.success = false;
        result.message = "cannot open " + path;
        return result;
    }
    out.write(reinterpret_cast<const char*>(buffer.data()),
              static_cast<std::streamsize>(buffer.size()));
    result.success = static_cast<bool>(out);
    if (!result.success) result.message = "write failed";
    else MSCAN_LOG_INFO(kTag, "wrote %s (%zu bytes, %zu triangles)", path.c_str(), buffer.size(),
                        mesh.triangleCount());
    return result;
}

}  // namespace mscan
