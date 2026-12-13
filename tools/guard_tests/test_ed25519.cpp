#include <string>

#include "test_framework.h"
#include "mscan_gate/ed25519.h"
#include "mscan_gate/sha512.h"

using namespace msgate;

namespace {

PublicKey pubFromHex(const char* hex) {
    PublicKey pub{};
    const auto bytes = gtest::fromHex(hex);
    std::memcpy(pub.data(), bytes.data(), 32);
    return pub;
}

SignatureBytes sigFromHex(const char* hex) {
    SignatureBytes sig{};
    const auto bytes = gtest::fromHex(hex);
    std::memcpy(sig.data(), bytes.data(), 64);
    return sig;
}

bool verifyText(const std::string& message, const char* sigHex, const char* pubHex) {
    return ed25519Verify(message, sigFromHex(sigHex), pubFromHex(pubHex));
}

}  // namespace

void testEd25519RfcVectors() {
    // RFC 8032 §7.1, test 1: empty message.
    CHECK_TRUE(verifyText(
        "",
        "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155"
        "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
        "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"));

    // RFC 8032 §7.1, test 2: one-byte message 0x72.
    CHECK_TRUE(verifyText(
        "\x72",
        "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da"
        "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00",
        "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c"));
}

void testEd25519RejectsBadInput() {
    const char* pub = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a";
    const char* sig =
        "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155"
        "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b";

    // Message tampering.
    CHECK_FALSE(verifyText("x", sig, pub));
    // Signature tampering.
    SignatureBytes bad = sigFromHex(sig);
    bad[10] ^= 0x40;
    CHECK_FALSE(ed25519Verify(std::string(""), bad, pubFromHex(pub)));
    // Public key tampering (flip a bit in y; decompression may still succeed,
    // but verification must fail).
    PublicKey badPub = pubFromHex(pub);
    badPub[5] ^= 0x10;
    CHECK_FALSE(ed25519Verify(std::string(""), sigFromHex(sig), badPub));

    // Non-canonical S (S + L) must be rejected: malleability guard.
    const auto sBytes = gtest::fromHex(
        "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b");
    uint32_t s[8];
    for (int i = 0; i < 8; ++i) {
        s[i] = sBytes[i * 4] | (sBytes[i * 4 + 1] << 8) | (sBytes[i * 4 + 2] << 16) |
               (static_cast<uint32_t>(sBytes[i * 4 + 3]) << 24);
    }
    const uint32_t L[8] = {0x5CF5D3EDu, 0x5812631Au, 0xA2F79CD6u, 0x14DEF9DEu,
                           0u, 0u, 0u, 0x10000000u};
    uint64_t carry = 0;
    for (int i = 0; i < 8; ++i) {
        const uint64_t sum = static_cast<uint64_t>(s[i]) + L[i] + carry;
        s[i] = static_cast<uint32_t>(sum);
        carry = sum >> 32;
    }
    SignatureBytes malleable{}, original = sigFromHex(sig);
    std::memcpy(malleable.data(), original.data(), 32);
    for (int i = 0; i < 8; ++i) {
        malleable[32 + i * 4 + 0] = static_cast<uint8_t>(s[i]);
        malleable[32 + i * 4 + 1] = static_cast<uint8_t>(s[i] >> 8);
        malleable[32 + i * 4 + 2] = static_cast<uint8_t>(s[i] >> 16);
        malleable[32 + i * 4 + 3] = static_cast<uint8_t>(s[i] >> 24);
    }
    CHECK_FALSE(ed25519Verify(std::string(""), malleable, pubFromHex(pub)));

    // Small-order public key: identity encoding must be refused up front.
    PublicKey identity{};
    identity[0] = 1;
    CHECK_FALSE(ed25519Verify(std::string(""), original, identity));
}

void testEd25519SignRoundTrip() {
    uint8_t seed[32];
    for (int i = 0; i < 32; ++i) seed[i] = static_cast<uint8_t>(200 - i);

    Scalar32 scalar{};
    PublicKey pub{};
    ed25519KeypairFromSeed(seed, scalar, pub);

    const std::string message = "licence|device=abc|nonce=42";
    SignatureBytes sig{};
    PublicKey signerPub{};
    CHECK_TRUE(ed25519SignWithScalar(scalar, reinterpret_cast<const uint8_t*>(message.data()),
                                     message.size(), sig, signerPub));
    CHECK_TRUE(signerPub == pub);
    CHECK_TRUE(ed25519Verify(message, sig, pub));

    // Deterministic (nonce derived from the key + message).
    SignatureBytes sig2{};
    PublicKey signerPub2{};
    ed25519SignWithScalar(scalar, reinterpret_cast<const uint8_t*>(message.data()),
                          message.size(), sig2, signerPub2);
    CHECK_TRUE(sig == sig2);

    // Different message accepts only its own signature.
    CHECK_FALSE(ed25519Verify(message + "!", sig, pub));
}

void testEd25519SelfTest() { CHECK_TRUE(ed25519SelfTest()); }

void testX25519SelfTest() { CHECK_TRUE(x25519SelfTest()); }

void testX25519SharedSecret() {
    // Two parties must arrive at the same secret.
    Scalar32 alice{};
    Scalar32 bob{};
    for (int i = 0; i < 32; ++i) {
        alice[i] = static_cast<uint8_t>(i + 1);
        bob[i] = static_cast<uint8_t>(255 - i);
    }
    Scalar32 alicePub = alice;
    Scalar32 bobPub = bob;
    CHECK_TRUE(x25519Base(alicePub));
    CHECK_TRUE(x25519Base(bobPub));

    Scalar32 aliceShared = alice;
    Scalar32 bobPoint = bobPub;
    CHECK_TRUE(x25519(aliceShared, bobPoint));

    Scalar32 bobShared = bob;
    Scalar32 alicePoint = alicePub;
    CHECK_TRUE(x25519(bobShared, alicePoint));

    CHECK_TRUE(aliceShared == bobShared);
}
