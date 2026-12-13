// Stateless crypto entry points used by the JNI bridge and the CLI tools.
//
// The engine is deliberately *stateless*: Android owns persistence (Keystore-
// encrypted preferences), the licence server owns token issuance. What lives
// here is the part that must not be patchable from Java/Kotlin with a
// one-line `return true`: signature checking, token parsing, sealing of the
// local lease, device key derivation and the SRP client.
#pragma once

#include <array>
#include <atomic>
#include <cstdint>
#include <string>

#include "mscan_gate/ed25519.h"
#include "mscan_gate/license.h"

namespace msgate {

/** Result codes shared with Kotlin; keep in sync with GuardResult.kt. */
enum class Code : int32_t {
    Ok = 0,
    Malformed = 1,
    BadSignature = 2,
    WrongDevice = 3,
    Expired = 4,
    NotYetValid = 5,
    UnknownKey = 6,
    Unsupported = 7,
    ClockTampered = 8,
    SealInvalid = 9,
    SelfTestFailed = 10,
    KeyStoreError = 11,
    NoNetwork = 12,
    ServerRejected = 13,
};

/** Compiled-in trust anchors. Public keys only; signing keys never ship. */
struct Anchors {
    static const std::array<PublicKey, 2>& keys();
    static size_t count();
    static std::string keyIds();
};

/** True when the crypto self-tests pass in this binary. Cached after first call. */
bool selfTestOk();

/**
 * Derives the device identity keypair from a 32-byte seed (kept by Kotlin in
 * Keystore-encrypted storage). Outputs are hex strings for easy transport.
 */
bool deriveDeviceKey(const uint8_t seed[32], std::string& outPublicHex);

/** Signs `message` with the device key; returns hex signature. */
bool signWithDeviceKey(const uint8_t seed[32], const std::string& message,
                       std::string& outSignatureHex);

/** Verifies a `LIC1.` token against the embedded anchors and this device key. */
Code verifyLicenseToken(const std::string& token, const std::string& devicePublicHex,
                        int64_t nowSeconds, std::string& outSummaryJson);

/**
 * Seal/open the offline lease: HMAC-SHA512 over the payload keyed by the
 * device seed. A patched app that edits the lease file in preferences cannot
 * forge a new seal without the seed, and the seed is protected by the TEE.
 */
bool sealLease(const uint8_t seed[32], const std::string& payload, std::string& outHex);
bool openLease(const uint8_t seed[32], const std::string& sealedHex, std::string& outPayload);

/**
 * Ed25519 public-key derivation from a seed, base64url encoded — used by the
 * activation UI to show the device fingerprint to support.
 */
std::string fingerprintFromPublic(const std::string& publicHex);

/**
 * Process-wide "licensed" latch consumed by libscanner_native. Only
 * verifyLicenseToken() can flip it to true, which is why the latch lives here
 * and not in Kotlin: patching the UI cannot set it.
 */
void setLicensed(bool licensed);
bool isLicensed();

/**
 * Session key of the licence that unlocked this process. Only set by a
 * successful verifyLicenseToken() (never by the licence latch alone), and the
 * scanner engine cannot start without it — see mscan_gate/session.h.
 */
bool currentSessionKey(std::array<uint8_t, 32>& out);
void setCurrentSessionKey(const uint8_t key[32]);

}  // namespace msgate
