// Ed25519 (RFC 8032) signature verification + Diffie-Hellman on the same curve.
//
// Verification only needs public data, so it does not touch secrets and does
// not need constant-time behaviour. The DH helper *does* handle secrets and is
// therefore written with a fixed-window ladder and constant-time table reads.
//
// The scalar field arithmetic here is textbook radix-2^21: enough for a handful
// of verifications per app launch, not for bulk signing.
#pragma once

#include <array>
#include <cstdint>
#include <string>

namespace msgate {

using PublicKey = std::array<uint8_t, 32>;
using SignatureBytes = std::array<uint8_t, 64>;
using Scalar32 = std::array<uint8_t, 32>;

/**
 * RFC 8032 §5.1.7 verification, but *strict*:
 *   - S must be canonical (S < L), which the RFC requires and which blocks
 *     signature malleability;
 *   - compact/non-canonical point encodings are rejected;
 *   - the small-order public key / R points are rejected.
 * Group-equation mode (cofactorless) is used, matching libsodium.
 */
bool ed25519Verify(const uint8_t* message, size_t messageLen,
                   const SignatureBytes& signature, const PublicKey& publicKey);

bool ed25519Verify(const std::string& message, const SignatureBytes& signature,
                   const PublicKey& publicKey);

/** Raw X25519 scalar multiplication of a clamped scalar with u = 9 (base). */
bool x25519Base(Scalar32& scalarInOut);
/** Raw X25519(scalar, point) for a Montgomery u-coordinate. */
bool x25519(Scalar32& scalarInOut, Scalar32& pointInOut);

/**
 * Signs with a secret scalar that is *already* the clamped SHA-512 expansion
 * of a seed's first half. The handshake proof uses this to avoid ever keeping
 * the 32-byte seed in memory on the device.
 */
bool ed25519SignWithScalar(const Scalar32& secretScalar, const uint8_t* message,
                           size_t messageLen, SignatureBytes& outSignature,
                           PublicKey& outPublicKey);

/**
 * Clamps a random 32-byte value into a valid Ed25519 secret scalar and
 * derives the matching public key. Used once per install to provision the
 * device identity key inside the native library.
 */
bool ed25519KeypairFromSeed(const uint8_t seed[32], Scalar32& outScalar,
                            PublicKey& outPublic);

/** SHA-512 of the message, reduced mod L. Part of the Ed25519 nonce hash chain. */
std::array<uint8_t, 32> sha512Half(const std::string& message);

/** True when the 32-byte string is a canonically encoded curve point. */
bool isValidPointEncoding(const PublicKey& encoded);

/**
 * Known-answer self-tests (RFC 8032 vector 1, RFC 7748 vector 1, plus a
 * malleability rejection). Run once when the guard library loads; a failure
 * means the binary was tampered with or the compiler miscompiled the code.
 */
bool ed25519SelfTest();
bool x25519SelfTest();

}  // namespace msgate
