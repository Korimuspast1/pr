#include "mscan_gate/sha512.h"

#include <cerrno>
#include <cstring>

#include <fcntl.h>
#include <sys/random.h>
#include <unistd.h>

namespace msgate {
namespace {

constexpr uint64_t kK[80] = {
    0x428a2f98d728ae22ULL, 0x7137449123ef65cdULL, 0xb5c0fbcfec4d3b2fULL, 0xe9b5dba58189dbbcULL,
    0x3956c25bf348b538ULL, 0x59f111f1b605d019ULL, 0x923f82a4af194f9bULL, 0xab1c5ed5da6d8118ULL,
    0xd807aa98a3030242ULL, 0x12835b0145706fbeULL, 0x243185be4ee4b28cULL, 0x550c7dc3d5ffb4e2ULL,
    0x72be5d74f27b896fULL, 0x80deb1fe3b1696b1ULL, 0x9bdc06a725c71235ULL, 0xc19bf174cf692694ULL,
    0xe49b69c19ef14ad2ULL, 0xefbe4786384f25e3ULL, 0x0fc19dc68b8cd5b5ULL, 0x240ca1cc77ac9c65ULL,
    0x2de92c6f592b0275ULL, 0x4a7484aa6ea6e483ULL, 0x5cb0a9dcbd41fbd4ULL, 0x76f988da831153b5ULL,
    0x983e5152ee66dfabULL, 0xa831c66d2db43210ULL, 0xb00327c898fb213fULL, 0xbf597fc7beef0ee4ULL,
    0xc6e00bf33da88fc2ULL, 0xd5a79147930aa725ULL, 0x06ca6351e003826fULL, 0x142929670a0e6e70ULL,
    0x27b70a8546d22ffcULL, 0x2e1b21385c26c926ULL, 0x4d2c6dfc5ac42aedULL, 0x53380d139d95b3dfULL,
    0x650a73548baf63deULL, 0x766a0abb3c77b2a8ULL, 0x81c2c92e47edaee6ULL, 0x92722c851482353bULL,
    0xa2bfe8a14cf10364ULL, 0xa81a664bbc423001ULL, 0xc24b8b70d0f89791ULL, 0xc76c51a30654be30ULL,
    0xd192e819d6ef5218ULL, 0xd69906245565a910ULL, 0xf40e35855771202aULL, 0x106aa07032bbd1b8ULL,
    0x19a4c116b8d2d0c8ULL, 0x1e376c085141ab53ULL, 0x2748774cdf8eeb99ULL, 0x34b0bcb5e19b48a8ULL,
    0x391c0cb3c5c95a63ULL, 0x4ed8aa4ae3418acbULL, 0x5b9cca4f7763e373ULL, 0x682e6ff3d6b2b8a3ULL,
    0x748f82ee5defb2fcULL, 0x78a5636f43172f60ULL, 0x84c87814a1f0ab72ULL, 0x8cc702081a6439ecULL,
    0x90befffa23631e28ULL, 0xa4506cebde82bde9ULL, 0xbef9a3f7b2c67915ULL, 0xc67178f2e372532bULL,
    0xca273eceea26619cULL, 0xd186b8c721c0c207ULL, 0xeada7dd6cde0eb1eULL, 0xf57d4f7fee6ed178ULL,
    0x06f067aa72176fbaULL, 0x0a637dc5a2c898a6ULL, 0x113f9804bef90daeULL, 0x1b710b35131c471bULL,
    0x28db77f523047d84ULL, 0x32caab7b40c72493ULL, 0x3c9ebe0a15c9bebcULL, 0x431d67c49c100d4cULL,
    0x4cc5d4becb3e42b6ULL, 0x597f299cfc657e2aULL, 0x5fcb6fab3ad6faecULL, 0x6c44198c4a475817ULL,
};

inline uint64_t rotr(uint64_t x, unsigned n) { return (x >> n) | (x << (64 - n)); }
inline uint64_t ch(uint64_t x, uint64_t y, uint64_t z) { return (x & y) ^ (~x & z); }
inline uint64_t maj(uint64_t x, uint64_t y, uint64_t z) { return (x & y) ^ (x & z) ^ (y & z); }
inline uint64_t bigSigma0(uint64_t x) { return rotr(x, 28) ^ rotr(x, 34) ^ rotr(x, 39); }
inline uint64_t bigSigma1(uint64_t x) { return rotr(x, 14) ^ rotr(x, 18) ^ rotr(x, 41); }
inline uint64_t smallSigma0(uint64_t x) { return rotr(x, 1) ^ rotr(x, 8) ^ (x >> 7); }
inline uint64_t smallSigma1(uint64_t x) { return rotr(x, 19) ^ rotr(x, 61) ^ (x >> 6); }

}  // namespace

Sha512::Sha512() {
    state_ = {0x6a09e667f3bcc908ULL, 0xbb67ae8584caa73bULL, 0x3c6ef372fe94f82bULL,
              0xa54ff53a5f1d36f1ULL, 0x510e527fade682d1ULL, 0x9b05688c2b3e6c1fULL,
              0x1f83d9abfb41bd6bULL, 0x5be0cd19137e2179ULL};
}

void Sha512::processBlock(const uint8_t* block) {
    uint64_t w[80];
    for (int i = 0; i < 16; ++i) {
        w[i] = (static_cast<uint64_t>(block[i * 8]) << 56) |
               (static_cast<uint64_t>(block[i * 8 + 1]) << 48) |
               (static_cast<uint64_t>(block[i * 8 + 2]) << 40) |
               (static_cast<uint64_t>(block[i * 8 + 3]) << 32) |
               (static_cast<uint64_t>(block[i * 8 + 4]) << 24) |
               (static_cast<uint64_t>(block[i * 8 + 5]) << 16) |
               (static_cast<uint64_t>(block[i * 8 + 6]) << 8) |
               (static_cast<uint64_t>(block[i * 8 + 7]));
    }
    for (int i = 16; i < 80; ++i) {
        w[i] = smallSigma1(w[i - 2]) + w[i - 7] + smallSigma0(w[i - 15]) + w[i - 16];
    }

    uint64_t a = state_[0], b = state_[1], c = state_[2], d = state_[3];
    uint64_t e = state_[4], f = state_[5], g = state_[6], h = state_[7];
    for (int i = 0; i < 80; ++i) {
        const uint64_t t1 = h + bigSigma1(e) + ch(e, f, g) + kK[i] + w[i];
        const uint64_t t2 = bigSigma0(a) + maj(a, b, c);
        h = g; g = f; f = e; e = d + t1;
        d = c; c = b; b = a; a = t1 + t2;
    }
    state_[0] += a; state_[1] += b; state_[2] += c; state_[3] += d;
    state_[4] += e; state_[5] += f; state_[6] += g; state_[7] += h;
}

void Sha512::update(const void* data, size_t size) {
    if (finished_) return;
    const auto* input = static_cast<const uint8_t*>(data);
    totalLen_ += size;
    while (size > 0) {
        const size_t room = kBlockSize - bufferLen_;
        const size_t take = size < room ? size : room;
        std::memcpy(buffer_.data() + bufferLen_, input, take);
        bufferLen_ += take;
        input += take;
        size -= take;
        if (bufferLen_ == kBlockSize) {
            processBlock(buffer_.data());
            bufferLen_ = 0;
        }
    }
}

void Sha512::pad() {
    const uint64_t bitLenLo = totalLen_ << 3;
    const uint64_t bitLenHi = totalLen_ >> 61;
    const uint8_t padByte = 0x80;
    update(&padByte, 1);
    const uint8_t zero = 0;
    while (bufferLen_ != 112) update(&zero, 1);
    uint8_t len[16];
    for (int i = 0; i < 8; ++i) len[i] = static_cast<uint8_t>(bitLenHi >> (56 - i * 8));
    for (int i = 0; i < 8; ++i) len[8 + i] = static_cast<uint8_t>(bitLenLo >> (56 - i * 8));
    update(len, sizeof(len));
}

std::array<uint8_t, Sha512::kDigestSize> Sha512::finish() {
    if (!finished_) {
        pad();
        finished_ = true;
    }
    std::array<uint8_t, kDigestSize> digest{};
    for (int i = 0; i < 8; ++i) {
        for (int j = 0; j < 8; ++j) {
            digest[i * 8 + j] = static_cast<uint8_t>(state_[i] >> (56 - j * 8));
        }
    }
    return digest;
}

std::array<uint8_t, Sha512::kDigestSize> Sha512::hash(const void* data, size_t size) {
    Sha512 h;
    h.update(data, size);
    return h.finish();
}

std::array<uint8_t, Sha512::kDigestSize> Sha512::hash(const std::string& data) {
    return hash(data.data(), data.size());
}

std::array<uint8_t, 64> hmacSha512(const uint8_t* key, size_t keyLen,
                                   const void* data, size_t dataLen) {
    uint8_t block[Sha512::kBlockSize] = {0};
    if (keyLen > Sha512::kBlockSize) {
        const auto hashed = Sha512::hash(key, keyLen);
        std::memcpy(block, hashed.data(), hashed.size());
    } else if (keyLen > 0) {
        std::memcpy(block, key, keyLen);
    }

    uint8_t innerPad[Sha512::kBlockSize];
    uint8_t outerPad[Sha512::kBlockSize];
    for (size_t i = 0; i < Sha512::kBlockSize; ++i) {
        innerPad[i] = static_cast<uint8_t>(block[i] ^ 0x36);
        outerPad[i] = static_cast<uint8_t>(block[i] ^ 0x5c);
    }

    Sha512 inner;
    inner.update(innerPad, sizeof(innerPad));
    inner.update(data, dataLen);
    const auto innerDigest = inner.finish();

    Sha512 outer;
    outer.update(outerPad, sizeof(outerPad));
    outer.update(innerDigest.data(), innerDigest.size());
    std::array<uint8_t, 64> result = outer.finish();

    secureZero(block, sizeof(block));
    secureZero(innerPad, sizeof(innerPad));
    secureZero(outerPad, sizeof(outerPad));
    return result;
}

std::array<uint8_t, 64> hmacSha512(const std::array<uint8_t, 32>& key,
                                   const std::string& data) {
    return hmacSha512(key.data(), key.size(), data.data(), data.size());
}

std::vector<uint8_t> hkdfExpand(const std::array<uint8_t, 32>& secret,
                                const std::string& info, size_t outLen) {
    std::vector<uint8_t> out;
    out.reserve(outLen);
    uint8_t previous[64] = {0};
    size_t previousLen = 0;
    uint8_t counter = 1;
    while (out.size() < outLen) {
        Sha512 h;
        // The secret is the IKM of the expand step; without feeding it the
        // derived material would not depend on the device key at all.
        h.update(secret.data(), secret.size());
        h.update(previous, previousLen);
        h.update(info.data(), info.size());
        h.update(&counter, 1);
        const auto block = h.finish();
        const size_t need = outLen - out.size();
        const size_t take = need < block.size() ? need : block.size();
        out.insert(out.end(), block.begin(), block.begin() + static_cast<long>(take));
        std::memcpy(previous, block.data(), block.size());
        previousLen = block.size();
        ++counter;
    }
    secureZero(previous, sizeof(previous));
    return out;
}

bool constantTimeEquals(const uint8_t* a, const uint8_t* b, size_t len) {
    uint8_t diff = 0;
    for (size_t i = 0; i < len; ++i) diff |= static_cast<uint8_t>(a[i] ^ b[i]);
    // volatile stops the compiler from turning this into an early-exit compare
    volatile uint8_t sink = diff;
    return sink == 0;
}

void secureZero(void* data, size_t size) {
    volatile uint8_t* p = static_cast<volatile uint8_t*>(data);
    for (size_t i = 0; i < size; ++i) p[i] = 0;
}

std::string toHex(const uint8_t* data, size_t size) {
    static const char* digits = "0123456789abcdef";
    std::string out;
    out.reserve(size * 2);
    for (size_t i = 0; i < size; ++i) {
        out.push_back(digits[data[i] >> 4]);
        out.push_back(digits[data[i] & 0x0F]);
    }
    return out;
}

std::vector<uint8_t> fromHex(const std::string& hex) {
    std::vector<uint8_t> out;
    out.reserve(hex.size() / 2);
    const auto nibble = [](char c) -> int {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    };
    for (size_t i = 0; i + 1 < hex.size(); i += 2) {
        const int hi = nibble(hex[i]);
        const int lo = nibble(hex[i + 1]);
        if (hi < 0 || lo < 0) return {};
        out.push_back(static_cast<uint8_t>((hi << 4) | lo));
    }
    return out;
}

bool randomBytes(void* out, size_t size) {
    if (out == nullptr) return false;
    // getrandom(2) is available since API 28, which is our minSdk.
    size_t filled = 0;
    auto* p = static_cast<uint8_t*>(out);
    while (filled < size) {
        const ssize_t n = ::getrandom(p + filled, size - filled, 0);
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        filled += static_cast<size_t>(n);
    }
    return true;
}

}  // namespace msgate
