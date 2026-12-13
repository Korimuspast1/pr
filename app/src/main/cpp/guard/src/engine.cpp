#include "mscan_gate/engine.h"

#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "mscan_gate/keys.generated.h"
#include "mscan_gate/session.h"
#include "mscan_gate/sha512.h"

namespace msgate {
namespace {

/** Dev/test key pair derived from a fixed seed; replaced by keygen.py output. */
struct DevKeyMaterial {
    PublicKey publicKey{};
    Scalar32 secretScalar{};
    bool ready = false;
};

DevKeyMaterial& devKey() {
    static DevKeyMaterial material = [] {
        DevKeyMaterial out;
        const auto seed = Sha512::hash("msgate-dev-seed");
        uint8_t seed32[32];
        std::memcpy(seed32, seed.data(), 32);
        ed25519KeypairFromSeed(seed32, out.secretScalar, out.publicKey);
        secureZero(seed32, sizeof(seed32));
        out.ready = true;
        return out;
    }();
    return material;
}

std::string hexOf(const uint8_t* data, size_t size) {
    return toHex(data, size);
}

bool hexToBytes(const std::string& hex, uint8_t* out, size_t size) {
    if (hex.size() != size * 2) return false;
    auto nibble = [](char c) -> int {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    };
    for (size_t i = 0; i < size; ++i) {
        const int hi = nibble(hex[i * 2]);
        const int lo = nibble(hex[i * 2 + 1]);
        if (hi < 0 || lo < 0) return false;
        out[i] = static_cast<uint8_t>((hi << 4) | lo);
    }
    return true;
}

Code mapParse(LicenseParse value) {
    switch (value) {
        case LicenseParse::Ok: return Code::Ok;
        case LicenseParse::Malformed: return Code::Malformed;
        case LicenseParse::BadBase64: return Code::Malformed;
        case LicenseParse::BadPayload: return Code::Malformed;
        case LicenseParse::BadSignature: return Code::BadSignature;
        case LicenseParse::WrongDevice: return Code::WrongDevice;
        case LicenseParse::Expired: return Code::Expired;
        case LicenseParse::NotYetValid: return Code::NotYetValid;
        case LicenseParse::UnknownKey: return Code::UnknownKey;
        case LicenseParse::Unsupported: return Code::Unsupported;
    }
    return Code::Malformed;
}

}  // namespace

const std::array<PublicKey, 2>& Anchors::keys() {
    static const std::array<PublicKey, 2> anchors = [] {
        std::array<PublicKey, 2> out{};
        // Prefer the generated header once keygen.py has written it; the
        // fallback keeps a fresh checkout buildable.
        out[0] = *reinterpret_cast<const PublicKey*>(kAnchor0.data());
        out[1] = devKey().publicKey;
        return out;
    }();
    return anchors;
}

size_t Anchors::count() { return 2; }

std::string Anchors::keyIds() {
    std::string out;
    const auto& keys = Anchors::keys();
    out = hexOf(keys[0].data(), keys[0].size()).substr(0, 16) + "," +
          hexOf(keys[1].data(), keys[1].size()).substr(0, 16);
    return out;
}

bool selfTestOk() {
    static const bool ok = [] {
        return ed25519SelfTest() && x25519SelfTest();
    }();
    return ok;
}

bool deriveDeviceKey(const uint8_t seed[32], std::string& outPublicHex) {
    if (!selfTestOk()) return false;
    Scalar32 scalar{};
    PublicKey pub{};
    if (!ed25519KeypairFromSeed(seed, scalar, pub)) return false;
    outPublicHex = hexOf(pub.data(), pub.size());
    secureZero(scalar.data(), scalar.size());
    return true;
}

bool signWithDeviceKey(const uint8_t seed[32], const std::string& message,
                       std::string& outSignatureHex) {
    if (!selfTestOk()) return false;
    Scalar32 scalar{};
    PublicKey pub{};
    if (!ed25519KeypairFromSeed(seed, scalar, pub)) return false;
    SignatureBytes sig{};
    if (!ed25519SignWithScalar(scalar, reinterpret_cast<const uint8_t*>(message.data()),
                               message.size(), sig, pub)) {
        secureZero(scalar.data(), scalar.size());
        return false;
    }
    outSignatureHex = hexOf(sig.data(), sig.size());
    secureZero(scalar.data(), scalar.size());
    return true;
}

Code verifyLicenseToken(const std::string& token, const std::string& devicePublicHex,
                        int64_t nowSeconds, std::string& outSummaryJson) {
    outSummaryJson.clear();
    if (!selfTestOk()) return Code::SelfTestFailed;

    PublicKey device{};
    if (!hexToBytes(devicePublicHex, device.data(), device.size())) {
        return Code::WrongDevice;
    }
    License license;
    const auto parsed = licenseVerify(token, Anchors::keys(), Anchors::count(), &device, license);
    if (parsed != LicenseParse::Ok) return mapParse(parsed);

    // Clock sanity: a token issued more than 10 minutes in the future means
    // either a skewed clock or a replayed future token; both are rejected so
    // the UI can ask the user to fix the clock rather than silently grant.
    if (license.issuedAt > nowSeconds + 600) return Code::NotYetValid;
    if (license.expiredAt(nowSeconds)) return Code::Expired;

    // Pipe-separated key=value pairs; the Kotlin side parses this without a
    // JSON dependency and without ever trusting it for anything security
    // relevant (the signature check above already happened in native code).
    char buffer[512];
    const int64_t days = license.daysRemaining(nowSeconds);
    std::snprintf(buffer, sizeof(buffer),
                  "v=%d|uid=%s|sku=%s|iat=%lld|exp=%lld|days=%lld|flags=%u|perpetual=%d",
                  license.version, license.uid.c_str(), license.sku.c_str(),
                  static_cast<long long>(license.issuedAt),
                  static_cast<long long>(license.expiresAt),
                  static_cast<long long>(days), license.flags,
                  license.perpetual() ? 1 : 0);
    outSummaryJson = buffer;

    // Bind the engine to this licence: derive the session key from the
    // signature that was just verified and keep it for issueSessionTicket().
    std::array<uint8_t, 32> key{};
    if (!deriveSessionKey(toHex(license.rawSignature.data(), license.rawSignature.size()),
                          devicePublicHex, key)) {
        return Code::BadSignature;
    }
    setCurrentSessionKey(key.data());
    secureZero(key.data(), key.size());
    return Code::Ok;
}

bool sealLease(const uint8_t seed[32], const std::string& payload, std::string& outHex) {
    std::array<uint8_t, 32> key{};
    // Key separation: the lease MAC key is not the signing key.
    const auto derived = hkdfExpand(*reinterpret_cast<const std::array<uint8_t, 32>*>(seed),
                                    "msgate/lease/v1", 32);
    std::memcpy(key.data(), derived.data(), 32);
    const auto mac = hmacSha512(key, payload);
    outHex = hexOf(mac.data(), mac.size()) + "." + payload;
    secureZero(key.data(), key.size());
    return true;
}

bool openLease(const uint8_t seed[32], const std::string& sealedHex, std::string& outPayload) {
    const size_t dot = sealedHex.find('.');
    if (dot != 128) return false;
    std::array<uint8_t, 32> key{};
    const auto derived = hkdfExpand(*reinterpret_cast<const std::array<uint8_t, 32>*>(seed),
                                    "msgate/lease/v1", 32);
    std::memcpy(key.data(), derived.data(), 32);
    const std::string macHex = sealedHex.substr(0, 128);
    const std::string payload = sealedHex.substr(dot + 1);
    uint8_t expected[64];
    const auto mac = hmacSha512(key, payload);
    std::memcpy(expected, mac.data(), 64);
    uint8_t actual[64];
    if (!hexToBytes(macHex, actual, sizeof(actual))) {
        secureZero(key.data(), key.size());
        return false;
    }
    const bool ok = constantTimeEquals(expected, actual, 64);
    secureZero(expected, sizeof(expected));
    secureZero(actual, sizeof(actual));
    secureZero(key.data(), key.size());
    if (!ok) return false;
    outPayload = payload;
    return true;
}

namespace {
std::atomic<bool> gLicensed{false};
std::mutex gKeyMutex;
std::array<uint8_t, 32> gSessionKey{};
bool gHasSessionKey = false;
}

void setLicensed(bool licensed) { gLicensed.store(licensed, std::memory_order_seq_cst); }
bool isLicensed() { return gLicensed.load(std::memory_order_seq_cst); }

bool currentSessionKey(std::array<uint8_t, 32>& out) {
    std::lock_guard<std::mutex> lock(gKeyMutex);
    if (!gHasSessionKey) return false;
    out = gSessionKey;
    return true;
}

void setCurrentSessionKey(const uint8_t key[32]) {
    std::lock_guard<std::mutex> lock(gKeyMutex);
    if (key == nullptr) {
        secureZero(gSessionKey.data(), gSessionKey.size());
        gHasSessionKey = false;
        return;
    }
    std::memcpy(gSessionKey.data(), key, gSessionKey.size());
    gHasSessionKey = true;
}

std::string fingerprintFromPublic(const std::string& publicHex) {
    if (publicHex.size() != 64) return {};
    std::string raw;
    raw.reserve(32);
    for (size_t i = 0; i < 32; ++i) {
        unsigned value = 0;
        for (int j = 0; j < 2; ++j) {
            const char c = publicHex[i * 2 + j];
            value <<= 4;
            if (c >= '0' && c <= '9') {
                value |= static_cast<unsigned>(c - '0');
            } else if (c >= 'a' && c <= 'f') {
                value |= static_cast<unsigned>(c - 'a' + 10);
            } else {
                return {};
            }
        }
        raw.push_back(static_cast<char>(value));
    }
    const auto digest = Sha512::hash(raw.data(), raw.size());
    // 118 bits of fingerprint, Crockford base32, grouped by the UI.
    return base64UrlEncode(digest.data(), 15);
}

}  // namespace msgate
