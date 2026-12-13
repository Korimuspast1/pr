#include <cstring>
#include <string>
#include <vector>

#include "test_framework.h"
#include "mscan_gate/sha512.h"
#include "mscan_gate/srp.h"

using namespace msgate;

namespace {

std::vector<uint8_t> deterministicBytes(size_t len, uint8_t seed) {
    std::vector<uint8_t> out(len);
    uint64_t state = seed * 0x9E3779B97F4A7C15ULL + 0x123456789ABCDEFULL;
    for (size_t i = 0; i < len; ++i) {
        state = state * 6364136223846793005ULL + 1442695040888963407ULL;
        out[i] = static_cast<uint8_t>(state >> 33);
    }
    return out;
}

/** Right-pads (left-pads with zeros) a byte string to `len`. */
std::vector<uint8_t> padLeft(const std::vector<uint8_t>& in, size_t len) {
    if (in.size() >= len) return std::vector<uint8_t>(in.end() - static_cast<long>(len), in.end());
    std::vector<uint8_t> out(len, 0);
    std::memcpy(out.data() + (len - in.size()), in.data(), in.size());
    return out;
}

std::vector<uint8_t> srpK() {
    Sha512 h;
    const auto& n = srpGroupN();
    const uint8_t g = srpGroupG();
    h.update(n.data(), n.size());
    h.update(&g, 1);
    const auto digest = h.finish();
    return std::vector<uint8_t>(digest.begin(), digest.end());
}

/** Server ephemeral B = k*v + g^b mod N. */
std::vector<uint8_t> serverB(const std::vector<uint8_t>& verifier,
                             const std::vector<uint8_t>& bBytes,
                             std::vector<uint8_t>* outBPadded) {
    const auto& N = srpGroupN();
    const auto k = srpK();
    const auto kv = bnMulMod(k, verifier, N);
    const auto gb = bnExpMod(std::vector<uint8_t>{2}, bBytes, N);
    const auto B = bnAddMod(kv, gb, N);
    if (outBPadded) *outBPadded = padLeft(bBytes, 256);
    return padLeft(B, 256);
}

struct ExchangeResult {
    SrpClient client;
    std::vector<uint8_t> serverProof;
    std::vector<uint8_t> clientProof;
    std::vector<uint8_t> verifier;
};

ExchangeResult runExchange(const std::string& password) {
    const std::string identity = "user@example.com";
    const auto salt = deterministicBytes(16, 7);
    const auto bBytes = deterministicBytes(64, 9);
    const auto randomA = deterministicBytes(32, 11);

    ExchangeResult result;
    result.verifier = srpVerifier(identity, password, salt);
    const auto x = srpPrivateExponent(identity, password, salt);
    srpClientStart(identity, salt, x, randomA.data(), result.client);
    const auto B = serverB(result.verifier, bBytes, nullptr);

    Bytes64 m1{};
    srpClientFinish(result.client, B, m1);
    result.clientProof.assign(m1.begin(), m1.end());

    Bytes64 serverM1{};
    const auto bPadded = padLeft(bBytes, 256);
    srpServerProof(identity, salt, result.verifier, result.client.A, B, bPadded, serverM1);
    result.serverProof.assign(serverM1.begin(), serverM1.end());
    return result;
}

}  // namespace

void testSrpParity() {
    const auto exchange = runExchange("correct horse battery staple");
    CHECK_EQ_INT(exchange.clientProof.size(), 64);
    CHECK_TRUE(exchange.clientProof == exchange.serverProof);
}

void testSrpWrongPassword() {
    const auto good = runExchange("correct horse battery staple");
    const auto bad = runExchange("correct horse battery staple!");
    CHECK_TRUE(good.clientProof != bad.clientProof);
    // And the server would reject the wrong-password client proof.
    CHECK_TRUE(good.clientProof != bad.serverProof);
}

void testSrpDeterministic() {
    const auto a = runExchange("hunter2");
    const auto b = runExchange("hunter2");
    CHECK_TRUE(a.clientProof == b.clientProof);
    CHECK_TRUE(a.client.A == b.client.A);
}

void testSrpRejectsZeroServerB() {
    const std::string identity = "user@example.com";
    const auto salt = deterministicBytes(16, 3);
    const auto x = srpPrivateExponent(identity, "pw", salt);
    const auto randomA = deterministicBytes(32, 5);
    SrpClient client;
    CHECK_TRUE(srpClientStart(identity, salt, x, randomA.data(), client));

    std::vector<uint8_t> zeroB(256, 0);
    Bytes64 m1{};
    CHECK_FALSE(srpClientFinish(client, zeroB, m1));

    std::vector<uint8_t> shortB(10, 1);
    CHECK_FALSE(srpClientFinish(client, shortB, m1));

    // B == N is rejected too.
    Bytes64 m2{};
    CHECK_FALSE(srpClientFinish(client, srpGroupN(), m2));
}
