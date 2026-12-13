// SHA-256 (FIPS 180-4) + HMAC-SHA-256.
//
// Needed for the APK certificate pin: every signing tool (apksigner, keytool,
// Play Console) reports the certificate as a SHA-256 digest, so pinning that
// value makes the check comparable against an out-of-band source instead of a
// self-invented hash.
#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <string>

namespace msgate {

class Sha256 {
public:
    static constexpr size_t kDigestSize = 32;
    static constexpr size_t kBlockSize = 64;

    Sha256();
    Sha256(const Sha256&) = delete;
    Sha256& operator=(const Sha256&) = delete;

    void update(const void* data, size_t size);
    void update(const std::string& data) { update(data.data(), data.size()); }
    [[nodiscard]] std::array<uint8_t, kDigestSize> finish();

    static std::array<uint8_t, kDigestSize> hash(const void* data, size_t size);
    static std::array<uint8_t, kDigestSize> hash(const std::string& data);

private:
    void processBlock(const uint8_t* block);

    std::array<uint32_t, 8> state_{};
    std::array<uint8_t, kBlockSize> buffer_{};
    size_t bufferLen_ = 0;
    uint64_t totalLen_ = 0;
    bool finished_ = false;
};

std::array<uint8_t, 32> hmacSha256(const std::array<uint8_t, 32>& key, const std::string& message);

/** Lowercase hex. */
std::string toHex32(const std::array<uint8_t, 32>& value);

}  // namespace msgate
