// SHA-512 (FIPS 180-4) + HMAC-SHA-512 (RFC 2104) + HKDF-style expansion.
//
// Self-contained, no OpenSSL: the Android NDK does not ship a usable crypto
// library and pulling BoringSSL into the APK would only add surface area.
#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace msgate {

class Sha512 {
public:
    static constexpr size_t kDigestSize = 64;
    static constexpr size_t kBlockSize = 128;

    Sha512();
    Sha512(const Sha512&) = delete;
    Sha512& operator=(const Sha512&) = delete;

    void update(const void* data, size_t size);
    void update(const std::string& data) { update(data.data(), data.size()); }
    [[nodiscard]] std::array<uint8_t, kDigestSize> finish();

    static std::array<uint8_t, kDigestSize> hash(const void* data, size_t size);
    static std::array<uint8_t, kDigestSize> hash(const std::string& data);

private:
    void processBlock(const uint8_t* block);
    void pad();

    std::array<uint64_t, 8> state_{};
    std::array<uint8_t, kBlockSize> buffer_{};
    size_t bufferLen_ = 0;
    uint64_t totalLen_ = 0;
    bool finished_ = false;
};

/** HMAC-SHA-512 over arbitrary key length. */
std::array<uint8_t, 64> hmacSha512(const uint8_t* key, size_t keyLen,
                                   const void* data, size_t dataLen);
std::array<uint8_t, 64> hmacSha512(const std::array<uint8_t, 32>& key,
                                   const std::string& data);

/**
 * HKDF-SHA512 expand without the extract step: derives `outLen` bytes of key
 * material from a uniformly random 32-byte secret. (Extract is unnecessary for
 * a uniformly random IKM, which is what the handshake nonces give us.)
 */
std::vector<uint8_t> hkdfExpand(const std::array<uint8_t, 32>& secret,
                                const std::string& info, size_t outLen);

/** Constant-time comparison for two equal-length byte strings. */
bool constantTimeEquals(const uint8_t* a, const uint8_t* b, size_t len);

/** Best-effort memory wipe that the optimiser may not elide. */
void secureZero(void* data, size_t size);

/** Cryptographically secure random bytes from the OS CSPRNG. False on failure. */
bool randomBytes(void* out, size_t size);

/** Lowercase hex helpers shared by the licence/SRP modules. */
std::string toHex(const uint8_t* data, size_t size);
std::vector<uint8_t> fromHex(const std::string& hex);

}  // namespace msgate
