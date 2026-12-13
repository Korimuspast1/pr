// Offline licence token format and verification.
//
// A token is produced by the licence server (see tools/license_server and
// apps/guard-gen for the key tooling) and looks like:
//
//     LIC1.<base64url payload>.<base64url signature>
//
// The payload is canonical JSON:
//
//     {"v":1,"uid":"...","sku":"pro","iat":1730000000,"exp":1761536000,
//      "device":"<32-byte device pubkey, hex>","kid":"server-1","flags":3}
//
// The signature is Ed25519 over the *raw payload string exactly as it appears
// in the token*, so no JSON re-serialisation can change what was signed.
//
// Design notes:
//   - The signing key never ships in the app; only the public key does
//     (embedded in libscanner_guard, see keys.generated.h).
//   - `device` binds the token to the device key provisioned in the TEE-backed
//     keystore. A token copied to another device does not verify there.
//   - Tokens are checked offline against the embedded clock anchor; a token
//     that has never been seen online still works, which is the "no internet"
//     case for a paid app.
#pragma once

#include <array>
#include <cstdint>
#include <string>

#include "mscan_gate/ed25519.h"

namespace msgate {

/** Public key that signs licence tokens. Compiled in, never secret. */
struct LicenseTrustAnchor {
    PublicKey serverKey;
};

/** Raw parsed fields; strings point into the caller's buffer until release(). */
struct License {
    int version = 0;
    std::string uid;
    std::string sku;
    int64_t issuedAt = 0;
    int64_t expiresAt = 0;  // 0 == perpetual
    std::string deviceHex;  // expected device public key, lowercase hex
    std::string keyId;
    uint32_t flags = 0;
    // Ed25519 signature exactly as it appeared in the token; feeds the session
    // key derivation (see mscan_gate/session.h).
    std::array<uint8_t, 64> rawSignature{};

    bool perpetual() const { return expiresAt == 0; }
    bool expiredAt(int64_t nowSeconds) const {
        return !perpetual() && nowSeconds >= expiresAt;
    }
    int64_t daysRemaining(int64_t nowSeconds) const;
};

enum class LicenseParse {
    Ok,
    Malformed,       // not LIC1.<payload>.<sig>
    BadBase64,
    BadPayload,      // JSON shape / types unexpected
    BadSignature,    // Ed25519 verify failed
    WrongDevice,     // token bound to a different device key
    Expired,
    NotYetValid,     // iat far in the future: clock rollback or bogus token
    UnknownKey,      // kid not in the compiled-in trust anchors
    Unsupported,
};

const char* licenseParseName(LicenseParse value);

/**
 * Verifies structure, signature and (optionally) device binding. Does not
 * consult the clock: callers pass `nowSeconds` and inspect expiry separately
 * so the tamper monitor can distinguish "expired" from "forged".
 */
LicenseParse licenseVerify(const std::string& token,
                           const std::array<PublicKey, 2>& anchors,
                           size_t anchorCount,
                           const PublicKey* expectedDevice,
                           License& out);

/** base64url without padding, as used in tokens. */
std::string base64UrlEncode(const uint8_t* data, size_t size);
bool base64UrlDecode(const std::string& text, std::string& out);

}  // namespace msgate
