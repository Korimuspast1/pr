#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include <unistd.h>

#include "test_framework.h"
#include "mscan_gate/attest.h"
#include "mscan_gate/sha512.h"

using namespace msgate;

namespace {

void appendU32(std::vector<uint8_t>& out, uint32_t value) {
    for (int i = 0; i < 4; ++i) out.push_back(static_cast<uint8_t>(value >> (8 * i)));
}

void appendU16(std::vector<uint8_t>& out, uint16_t value) {
    for (int i = 0; i < 2; ++i) out.push_back(static_cast<uint8_t>(value >> (8 * i)));
}

void appendU64(std::vector<uint8_t>& out, uint64_t value) {
    for (int i = 0; i < 8; ++i) out.push_back(static_cast<uint8_t>(value >> (8 * i)));
}

/**
 * Builds a ZIP-shaped file with a real APK Signing Block between the entries
 * and the central directory, the way apksig lays it out.
 */
std::vector<uint8_t> buildFakeApk(const std::vector<uint8_t>& cert) {
    // signed data: [digests][certificates(cert)][attributes]
    std::vector<uint8_t> signedData;
    appendU32(signedData, 0);  // digest records
    std::vector<uint8_t> certificates;
    appendU32(certificates, static_cast<uint32_t>(cert.size()));
    certificates.insert(certificates.end(), cert.begin(), cert.end());
    appendU32(signedData, static_cast<uint32_t>(certificates.size()));
    signedData.insert(signedData.end(), certificates.begin(), certificates.end());
    appendU32(signedData, 0);  // attributes

    std::vector<uint8_t> signatures;
    appendU32(signatures, 0);

    std::vector<uint8_t> publicKey{0x2a};

    std::vector<uint8_t> signer;
    appendU32(signer, static_cast<uint32_t>(signedData.size()));
    signer.insert(signer.end(), signedData.begin(), signedData.end());
    appendU32(signer, static_cast<uint32_t>(signatures.size()));
    signer.insert(signer.end(), signatures.begin(), signatures.end());
    appendU32(signer, static_cast<uint32_t>(publicKey.size()));
    signer.insert(signer.end(), publicKey.begin(), publicKey.end());

    std::vector<uint8_t> signers;
    appendU32(signers, static_cast<uint32_t>(signer.size()));
    signers.insert(signers.end(), signer.begin(), signer.end());

    std::vector<uint8_t> v2;
    appendU32(v2, static_cast<uint32_t>(signers.size()));
    v2.insert(v2.end(), signers.begin(), signers.end());

    std::vector<uint8_t> pair;
    appendU64(pair, 4 + v2.size());
    appendU32(pair, 0x7109871au);  // APK Signature Scheme v2 block id
    pair.insert(pair.end(), v2.begin(), v2.end());

    const uint64_t blockSize = pair.size() + 8 + 16;
    std::vector<uint8_t> block;
    appendU64(block, blockSize);
    block.insert(block.end(), pair.begin(), pair.end());
    appendU64(block, blockSize);
    static const char kMagic[16] = {'A', 'P', 'K', ' ', 'S', 'i', 'g', ' ',
                                    'B', 'l', 'o', 'c', 'k', ' ', '4', '2'};
    block.insert(block.end(), kMagic, kMagic + 16);

    std::vector<uint8_t> file;
    // Local file header of one stored entry.
    file.push_back('P');
    file.push_back('K');
    file.push_back(3);
    file.push_back(4);
    for (int i = 0; i < 60; ++i) file.push_back(static_cast<uint8_t>(i));
    file.insert(file.end(), block.begin(), block.end());
    const uint32_t cdOffset = static_cast<uint32_t>(file.size());
    // Central directory: one record.
    file.push_back('P');
    file.push_back('K');
    file.push_back(1);
    file.push_back(2);
    for (int i = 0; i < 40; ++i) file.push_back(static_cast<uint8_t>(0xA0 + i));
    const uint32_t cdSize = static_cast<uint32_t>(file.size()) - cdOffset;
    // End of central directory record.
    file.push_back('P');
    file.push_back('K');
    file.push_back(5);
    file.push_back(6);
    appendU16(file, 0);  // disk number
    appendU16(file, 0);  // central directory disk
    appendU16(file, 1);  // records on this disk
    appendU16(file, 1);  // records total
    appendU32(file, cdSize);
    appendU32(file, cdOffset);
    appendU16(file, 0);  // comment length
    return file;
}

std::string writeFile(const std::vector<uint8_t>& data, const char* pattern) {
    std::vector<char> path(pattern, pattern + std::strlen(pattern) + 1);
    const int fd = mkstemp(path.data());
    if (fd < 0) return {};
    ssize_t written = ::write(fd, data.data(), data.size());
    ::close(fd);
    if (written != static_cast<ssize_t>(data.size())) return {};
    return std::string(path.data());
}

}  // namespace

void testAttestReadsV2Certificate() {
    const std::vector<uint8_t> cert = {0x30, 0x82, 0x01, 0x0a, 0xde, 0xad, 0xbe, 0xef};
    const std::string path = writeFile(buildFakeApk(cert), "/tmp/msgate-attest-XXXXXX");
    CHECK_FALSE(path.empty());
    const std::string digest = apkSigningCertDigest(path);
    const auto expected = Sha512::hash(cert.data(), cert.size());
    CHECK_TRUE(digest == toHex(expected.data(), expected.size()));
    std::remove(path.c_str());
}

void testAttestRejectsUnsignedApk() {
    char pathBuffer[] = "/tmp/msgate-attest-plain-XXXXXX";
    const int fd = mkstemp(pathBuffer);
    CHECK_TRUE(fd >= 0);
    const char payload[16] = "not an apk";
    CHECK_TRUE(::write(fd, payload, sizeof(payload)) == static_cast<ssize_t>(sizeof(payload)));
    ::close(fd);
    CHECK_TRUE(apkSigningCertDigest(pathBuffer).empty());
    std::remove(pathBuffer);
}

void testAttestTraceAndHookProbes() {
    // The test runner is not traced and does not map hook frameworks; the
    // functions must return false (not crash) when /proc is readable.
    CHECK_FALSE(isBeingTraced());
    CHECK_FALSE(hasHookFramework());
    std::string observed;
    bool traced = false;
    bool hooked = false;
    CHECK_TRUE(checkRuntimeIntegrity("", observed, traced, hooked));
    CHECK_FALSE(traced);
    CHECK_FALSE(hooked);
}
