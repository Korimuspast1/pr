#include "mscan_gate/stream.h"

#include <cstring>
#include <vector>

#include "mscan_gate/sha512.h"

namespace msgate {
namespace {

/** Block i of the keystream: SHA-512(key | nonce | counter | domain). */
std::array<uint8_t, 64> keystreamBlock(const StreamKey& key, uint64_t nonce, uint64_t counter) {
    Sha512 hasher;
    hasher.update(key.data(), key.size());
    uint8_t nonceBytes[8];
    uint8_t counterBytes[8];
    for (int i = 0; i < 8; ++i) {
        nonceBytes[i] = static_cast<uint8_t>(nonce >> (8 * i));
        counterBytes[i] = static_cast<uint8_t>(counter >> (8 * i));
    }
    hasher.update(nonceBytes, sizeof(nonceBytes));
    hasher.update(counterBytes, sizeof(counterBytes));
    hasher.update("msgate/stream/v1", 16);
    return hasher.finish();
}

std::array<uint8_t, 64> tagMaterial(const StreamKey& key, uint64_t nonce, const void* data,
                                    size_t size) {
    Sha512 hasher;
    hasher.update("msgate/tag/v1", 13);
    hasher.update(key.data(), key.size());
    uint8_t nonceBytes[8];
    for (int i = 0; i < 8; ++i) nonceBytes[i] = static_cast<uint8_t>(nonce >> (8 * i));
    hasher.update(nonceBytes, sizeof(nonceBytes));
    hasher.update(data, size);
    return hasher.finish();
}

}  // namespace

bool streamXor(const StreamKey& key, uint64_t nonce, uint8_t* data, size_t size) {
    if (data == nullptr && size != 0) return false;
    size_t offset = 0;
    uint64_t counter = 0;
    while (offset < size) {
        const auto block = keystreamBlock(key, nonce, counter++);
        const size_t take = (size - offset) < block.size() ? (size - offset) : block.size();
        for (size_t i = 0; i < take; ++i) data[offset + i] ^= block[i];
        offset += take;
    }
    return true;
}

bool streamXorFloats(const StreamKey& key, uint64_t nonce, float* data, size_t count) {
    if (data == nullptr && count != 0) return false;
    return streamXor(key, nonce, reinterpret_cast<uint8_t*>(data), count * sizeof(float));
}

std::array<uint8_t, 32> streamTag(const StreamKey& key, uint64_t nonce, const void* data,
                                  size_t size) {
    const auto material = tagMaterial(key, nonce, data, size);
    return *reinterpret_cast<const std::array<uint8_t, 32>*>(material.data());
}

bool streamTagEquals(const std::array<uint8_t, 32>& a, const std::array<uint8_t, 32>& b) {
    return constantTimeEquals(a.data(), b.data(), a.size());
}

}  // namespace msgate
