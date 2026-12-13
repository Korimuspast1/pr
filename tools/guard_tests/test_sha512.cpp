#include "test_framework.h"

#include "sha512_kat.h"
#include "mscan_gate/sha512.h"

using namespace msgate;

void testSha512Vectors() {
    CHECK_EQ_HEX(Sha512::hash(""), msgate_test::kSha512Empty);
    CHECK_EQ_HEX(Sha512::hash("abc"), msgate_test::kSha512Abc);

    Sha512 streamed;
    const std::string chunk("a");
    for (int i = 0; i < 1000; ++i) streamed.update(chunk);
    const auto thousand = streamed.finish();
    CHECK_EQ_HEX(thousand, msgate_test::kSha512ThousandAs);

    // Incremental vs one-shot must agree for odd buffer boundaries.
    const std::string payload(1000, 'x');
    const auto oneShot = Sha512::hash(payload);
    Sha512 split;
    split.update(payload.data(), 1);
    split.update(payload.data() + 1, 127);
    split.update(payload.data() + 128, payload.size() - 128);
    CHECK_EQ_HEX(split.finish(), gtest::toHex(oneShot));
}

void testHmac() {
    // RFC 4231 test case 2.
    const std::string key("Jefe");
    const std::string data("what do ya want for nothing?");
    const auto mac = hmacSha512(reinterpret_cast<const uint8_t*>(key.data()), key.size(),
                                data.data(), data.size());
    CHECK_EQ_HEX(mac,
                 "164b7a7bfcf819e2e395fbe73b56e0a387bd64222e831fd610270cd7ea250554"
                 "9758bf75c05a994a6d034f65f8f0e6fdcaeab1a34d4a6b4b636e070a38bce737");

    // Key longer than the block size exercises the hash-the-key branch.
    const std::string longKey(200, 'k');
    const auto longMac = hmacSha512(reinterpret_cast<const uint8_t*>(longKey.data()),
                                    longKey.size(), data.data(), data.size());
    CHECK_EQ_INT(longMac.size(), 64);
}

void testHkdf() {
    std::array<uint8_t, 32> ikm{};
    for (int i = 0; i < 32; ++i) ikm[i] = static_cast<uint8_t>(i);
    const auto a = hkdfExpand(ikm, "confirm", 32);
    const auto b = hkdfExpand(ikm, "confirm", 32);
    const auto c = hkdfExpand(ikm, "other", 32);
    CHECK_TRUE(a == b);
    CHECK_TRUE(a != c);
    const auto longOut = hkdfExpand(ikm, "confirm", 100);
    CHECK_EQ_INT(longOut.size(), 100);
    CHECK_TRUE(std::memcmp(longOut.data(), a.data(), 32) == 0);
}

void testConstantTime() {
    const uint8_t a[4] = {1, 2, 3, 4};
    const uint8_t b[4] = {1, 2, 3, 4};
    const uint8_t c[4] = {1, 2, 3, 5};
    CHECK_TRUE(constantTimeEquals(a, b, 4));
    CHECK_FALSE(constantTimeEquals(a, c, 4));
}
