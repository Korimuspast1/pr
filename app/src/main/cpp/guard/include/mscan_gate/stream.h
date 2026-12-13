// Counter-mode keystream built on SHA-512.
//
// The scanner core never receives raw depth frames: Kotlin encrypts them with
// the session key the guard handed to libscanner_native, and the reconstruction
// loop can only decrypt them with that same key. A patched APK that never
// verified a licence has no key, so the frames it feeds (if it even gets that
// far) are indistinguishable from noise and the TSDF integration produces an
// empty volume.
//
// This is intentionally a small, auditable construction (HKDF-expanded hash
// blocks XORed with the plaintext), not a full AEAD: the threat model is key
// possession, not chosen-ciphertext resistance.
#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <string>

namespace msgate {

using StreamKey = std::array<uint8_t, 32>;

/** XORs `size` bytes of the keystream for (key, nonce) into `data`. */
bool streamXor(const StreamKey& key, uint64_t nonce, uint8_t* data, size_t size);

/** Convenience wrapper for little-endian float arrays (depth buffers). */
bool streamXorFloats(const StreamKey& key, uint64_t nonce, float* data, size_t count);

/** RFC 8439-style tag over the ciphertext, so a tampered frame is rejected. */
std::array<uint8_t, 32> streamTag(const StreamKey& key, uint64_t nonce, const void* data,
                                  size_t size);

bool streamTagEquals(const std::array<uint8_t, 32>& a, const std::array<uint8_t, 32>& b);

}  // namespace msgate
