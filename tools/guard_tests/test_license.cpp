#include <array>
#include <cstring>
#include <string>
#include <vector>

#include "test_framework.h"
#include "mscan_gate/engine.h"
#include "mscan_gate/license.h"
#include "mscan_gate/sha512.h"

using namespace msgate;

namespace {

/** Deterministic test issuer: seed = SHA-512("test-issuer-<n>"). */
struct TestIssuer {
    Scalar32 scalar{};
    PublicKey publicKey{};

    explicit TestIssuer(const std::string& name) {
        const auto seed = Sha512::hash("test-issuer-" + name);
        ed25519KeypairFromSeed(seed.data(), scalar, publicKey);
    }

    std::string issue(const std::string& payload) const {
        SignatureBytes sig{};
        PublicKey pub{};
        ed25519SignWithScalar(scalar, reinterpret_cast<const uint8_t*>(payload.data()),
                              payload.size(), sig, pub);
        return "LIC1." + base64UrlEncode(reinterpret_cast<const uint8_t*>(payload.data()),
                                         payload.size()) +
               "." + base64UrlEncode(sig.data(), sig.size());
    }
};

std::string hexOf(const uint8_t* data, size_t size) {
    static const char* digits = "0123456789abcdef";
    std::string out;
    for (size_t i = 0; i < size; ++i) {
        out.push_back(digits[data[i] >> 4]);
        out.push_back(digits[data[i] & 0x0F]);
    }
    return out;
}

std::string payloadFor(const std::string& deviceHex, int64_t iat, int64_t exp,
                       const std::string& kid) {
    return "{\"v\":1,\"uid\":\"user-42\",\"sku\":\"pro\",\"iat\":" + std::to_string(iat) +
           ",\"exp\":" + std::to_string(exp) + ",\"device\":\"" + deviceHex +
           "\",\"kid\":\"" + kid + "\",\"flags\":3}";
}

TestIssuer& issuer() {
    static TestIssuer instance("anchor0");
    return instance;
}

std::array<PublicKey, 2> anchorsWith(const PublicKey& first) {
    std::array<PublicKey, 2> anchors{};
    anchors[0] = first;
    return anchors;
}

std::string deviceHexFromSeed(uint8_t seedByte) {
    uint8_t seed[32];
    std::memset(seed, seedByte, 32);
    std::string pubHex;
    deriveDeviceKey(seed, pubHex);
    return pubHex;
}

}  // namespace

void testLicenseDecodeAndVerify() {
    const std::string deviceHex = deviceHexFromSeed(7);
    const auto payload = payloadFor(deviceHex, 1700000000, 1731536000, "any");
    const auto token = issuer().issue(payload);

    License license;
    PublicKey device{};
    for (int i = 0; i < 32; ++i) device[i] = static_cast<uint8_t>(std::stoi(deviceHex.substr(i * 2, 2), nullptr, 16));
    const auto result = licenseVerify(token, anchorsWith(issuer().publicKey), 1, &device, license);
    CHECK_TRUE(result == LicenseParse::Ok);
    CHECK_TRUE(license.uid == "user-42");
    CHECK_TRUE(license.sku == "pro");
    CHECK_EQ_INT(license.issuedAt, 1700000000);
    CHECK_EQ_INT(license.expiresAt, 1731536000);
    CHECK_EQ_INT(license.flags, 3);
}

void testLicenseExpiry() {
    const std::string deviceHex = deviceHexFromSeed(8);
    const auto token = issuer().issue(payloadFor(deviceHex, 1700000000, 1700100000, "any"));
    License license;
    CHECK_TRUE(licenseVerify(token, anchorsWith(issuer().publicKey), 1, nullptr, license) ==
               LicenseParse::Ok);
    CHECK_TRUE(license.expiredAt(1700200000));
    CHECK_FALSE(license.expiredAt(1699900000));
    CHECK_EQ_INT(license.daysRemaining(1700000000), 1);
}

void testLicenseTamper() {
    const std::string deviceHex = deviceHexFromSeed(9);
    auto token = issuer().issue(payloadFor(deviceHex, 1700000000, 1731536000, "any"));

    License license;
    // Flip a character in the payload: signature must fail.
    std::string tampered = token;
    tampered[20] = tampered[20] == 'A' ? 'B' : 'A';
    CHECK_TRUE(licenseVerify(tampered, anchorsWith(issuer().publicKey), 1, nullptr, license) !=
               LicenseParse::Ok);

    // Strip the prefix.
    CHECK_TRUE(licenseVerify(token.substr(5), anchorsWith(issuer().publicKey), 1, nullptr,
                             license) == LicenseParse::Malformed);

    // Unknown key id.
    const auto other = issuer().issue(payloadFor(deviceHex, 1700000000, 1731536000, "nope"));
    CHECK_TRUE(licenseVerify(other, anchorsWith(issuer().publicKey), 1, nullptr, license) ==
               LicenseParse::UnknownKey);

    // Wrong device.
    uint8_t otherSeed[32];
    std::memset(otherSeed, 77, 32);
    std::string otherPub;
    deriveDeviceKey(otherSeed, otherPub);
    PublicKey otherDevice{};
    for (int i = 0; i < 32; ++i) otherDevice[i] = static_cast<uint8_t>(std::stoi(otherPub.substr(i * 2, 2), nullptr, 16));
    CHECK_TRUE(licenseVerify(token, anchorsWith(issuer().publicKey), 1, &otherDevice, license) ==
               LicenseParse::WrongDevice);

    // Signature bit flip.
    std::string sigFlip = token;
    sigFlip[sigFlip.size() - 1] = sigFlip.back() == 'A' ? 'B' : 'A';
    CHECK_TRUE(licenseVerify(sigFlip, anchorsWith(issuer().publicKey), 1, nullptr, license) !=
               LicenseParse::Ok);
}

void testLicenseDaysRemaining() {
    License license;
    license.expiresAt = 0;
    CHECK_EQ_INT(license.daysRemaining(1700000000), -1);
    license.expiresAt = 1700000000 + 86400 * 5;
    CHECK_EQ_INT(license.daysRemaining(1700000000), 5);
    CHECK_TRUE(license.expiredAt(1700000000 + 86400 * 5));
}

void testEngineTokenSummary() {
    // The engine wires anchors + device binding together; with the embedded
    // dev anchor the flow must round-trip end to end.
    uint8_t seed[32];
    std::memset(seed, 3, 32);
    std::string devicePub;
    CHECK_TRUE(deriveDeviceKey(seed, devicePub));

    // Sign with the dev anchor key material (same scalar as kAnchor0).
    const auto devSeed = Sha512::hash("msgate-dev-seed");
    Scalar32 devScalar{};
    PublicKey devPub{};
    ed25519KeypairFromSeed(devSeed.data(), devScalar, devPub);

    const std::string kid = hexOf(devPub.data(), devPub.size()).substr(0, 16);
    const auto payload = payloadFor(devicePub, 1700000000, 1731536000, kid);
    SignatureBytes sig{};
    PublicKey pub{};
    ed25519SignWithScalar(devScalar, reinterpret_cast<const uint8_t*>(payload.data()),
                          payload.size(), sig, pub);
    const auto token = "LIC1." + base64UrlEncode(reinterpret_cast<const uint8_t*>(payload.data()),
                                                 payload.size()) +
                       "." + base64UrlEncode(sig.data(), sig.size());

    std::string summary;
    const auto code = verifyLicenseToken(token, devicePub, 1710000000, summary);
    CHECK_TRUE(code == Code::Ok);
    CHECK_TRUE(summary.find("sku=pro") != std::string::npos);
    CHECK_TRUE(summary.find("uid=user-42") != std::string::npos);

    // Expired by the clock.
    CHECK_TRUE(verifyLicenseToken(token, devicePub, 1800000000, summary) == Code::Expired);
    // Issued in the future relative to the device clock.
    CHECK_TRUE(verifyLicenseToken(token, devicePub, 1690000000, summary) == Code::NotYetValid);
    // A different device.
    uint8_t otherSeed[32];
    std::memset(otherSeed, 4, 32);
    std::string otherPub;
    deriveDeviceKey(otherSeed, otherPub);
    CHECK_TRUE(verifyLicenseToken(token, otherPub, 1710000000, summary) == Code::WrongDevice);
}

void testLeaseSeal() {
    uint8_t seed[32];
    std::memset(seed, 11, 32);
    const std::string payload = "{\"exp\":1731536000,\"lastOnline\":1710000000}";
    std::string sealed;
    CHECK_TRUE(sealLease(seed, payload, sealed));
    CHECK_TRUE(sealed.size() > payload.size());
    std::string opened;
    CHECK_TRUE(openLease(seed, sealed, opened));
    CHECK_TRUE(opened == payload);

    // Any bit flip breaks the MAC.
    std::string broken = sealed;
    broken[0] = broken[0] == 'a' ? 'b' : 'a';
    CHECK_FALSE(openLease(seed, broken, opened));

    // A different device seed cannot open it.
    uint8_t otherSeed[32];
    std::memset(otherSeed, 12, 32);
    CHECK_FALSE(openLease(otherSeed, sealed, opened));
}

void testFingerprint() {
    uint8_t seed[32];
    std::memset(seed, 21, 32);
    std::string pubHex;
    deriveDeviceKey(seed, pubHex);
    const auto fingerprint = fingerprintFromPublic(pubHex);
    CHECK_EQ_INT(fingerprint.size(), 20);  // 15 bytes -> 20 base64url chars
    CHECK_TRUE(fingerprint == fingerprintFromPublic(pubHex));
    CHECK_TRUE(fingerprintFromPublic("zzzz").empty());
}

void testSelfTest() {
    CHECK_TRUE(selfTestOk());
}
