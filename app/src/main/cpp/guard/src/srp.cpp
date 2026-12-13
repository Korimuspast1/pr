// SRP-6a (RFC 5054 group, SHA-512) + the modular arithmetic it needs.
//
// The bignum is little-endian base 2^32, fixed at 2048 bits. Products are
// computed in 4096 bits and reduced with a schoolbook shift-and-subtract that
// is fast enough for the handful of modexps per handshake and easy to audit.

#include "mscan_gate/srp.h"

#include <cstring>

#include "mscan_gate/sha512.h"

namespace msgate {
namespace {

constexpr size_t kLimbs = 64;       // 2048 bits
constexpr size_t kWideLimbs = 128;  // 4096 bits

struct Bn {
    uint32_t limb[kLimbs];
    Bn() { std::memset(limb, 0, sizeof(limb)); }
};

struct BnWide {
    uint32_t limb[kWideLimbs];
    BnWide() { std::memset(limb, 0, sizeof(limb)); }
};

bool bnIsZero(const Bn& a) {
    uint32_t acc = 0;
    for (size_t i = 0; i < kLimbs; ++i) acc |= a.limb[i];
    return acc == 0;
}

int bnCompare(const Bn& a, const Bn& b) {
    for (int i = static_cast<int>(kLimbs) - 1; i >= 0; --i) {
        if (a.limb[i] != b.limb[i]) return a.limb[i] < b.limb[i] ? -1 : 1;
    }
    return 0;
}

void bnAddRaw(Bn& r, const Bn& a, const Bn& b) {
    uint64_t carry = 0;
    for (size_t i = 0; i < kLimbs; ++i) {
        const uint64_t sum = static_cast<uint64_t>(a.limb[i]) + b.limb[i] + carry;
        r.limb[i] = static_cast<uint32_t>(sum);
        carry = sum >> 32;
    }
}

/** r = a - b, requires a >= b. */
void bnSubRaw(Bn& r, const Bn& a, const Bn& b) {
    int64_t borrow = 0;
    for (size_t i = 0; i < kLimbs; ++i) {
        int64_t diff = static_cast<int64_t>(a.limb[i]) - b.limb[i] - borrow;
        if (diff < 0) {
            diff += (int64_t(1) << 32);
            borrow = 1;
        } else {
            borrow = 0;
        }
        r.limb[i] = static_cast<uint32_t>(diff);
    }
}

void bnAddMod(Bn& r, const Bn& a, const Bn& b, const Bn& n) {
    Bn sum;
    bnAddRaw(sum, a, b);
    if (bnCompare(sum, n) >= 0) {
        Bn reduced;
        bnSubRaw(reduced, sum, n);
        r = reduced;
    } else {
        r = sum;
    }
}

void bnSubMod(Bn& r, const Bn& a, const Bn& b, const Bn& n) {
    if (bnCompare(a, b) >= 0) {
        bnSubRaw(r, a, b);
    } else {
        Bn delta, out;
        bnSubRaw(delta, b, a);
        bnSubRaw(out, n, delta);
        r = out;
    }
}

/** Big-endian bytes -> number. Bytes above 2048 bits are truncated from the left. */
Bn bnFromBigEndian(const uint8_t* data, size_t len) {
    Bn r;
    for (size_t i = 0; i < len; ++i) {
        const size_t byteFromRight = len - 1 - i;
        const size_t limbIndex = byteFromRight / 4;
        const size_t shift = (byteFromRight % 4) * 8;
        if (limbIndex >= kLimbs) return Bn{};  // more than 2048 bits
        r.limb[limbIndex] |= static_cast<uint32_t>(data[i]) << shift;
    }
    return r;
}

std::vector<uint8_t> bnToBigEndian(const Bn& a, size_t len) {
    std::vector<uint8_t> out(len, 0);
    for (size_t i = 0; i < len; ++i) {
        const size_t byteFromRight = len - 1 - i;
        const size_t limbIndex = byteFromRight / 4;
        const size_t shift = (byteFromRight % 4) * 8;
        if (limbIndex >= kLimbs) continue;
        out[i] = static_cast<uint8_t>(a.limb[limbIndex] >> shift);
    }
    return out;
}

/** Wide product of two 2048-bit values. */
void bnMulWide(BnWide& r, const Bn& a, const Bn& b) {
    for (size_t i = 0; i < kLimbs; ++i) {
        if (a.limb[i] == 0) continue;
        uint64_t carry = 0;
        for (size_t j = 0; j < kLimbs; ++j) {
            const unsigned __int128 t = static_cast<unsigned __int128>(a.limb[i]) * b.limb[j] +
                                        r.limb[i + j] + carry;
            r.limb[i + j] = static_cast<uint32_t>(t);
            carry = static_cast<uint64_t>(t >> 32);
        }
        r.limb[i + kLimbs] = static_cast<uint32_t>(carry);
    }
}

/**
 * r = a * b mod n for n > 2^2047 (true for the SRP group order and N itself).
 *
 * The 4096-bit product is consumed one bit at a time into a 2048-bit
 * remainder. Because n is more than half of 2^2048, the remainder stays
 * below 2n, so at most one subtraction per bit is needed. The one subtlety
 * is that shifting can carry past 2^2048; that implicit bit is folded back
 * in by adding (2^2048 - n), which equals the carry's contribution mod n.
 */
void bnMulMod(Bn& r, const Bn& aIn, const Bn& bIn, const Bn& n) {
    // Reduce inputs first so the invariant remainder < n holds at the start.
    Bn a = aIn;
    Bn b = bIn;
    while (bnCompare(a, n) >= 0) bnSubMod(a, a, n, n);
    while (bnCompare(b, n) >= 0) bnSubMod(b, b, n, n);

    BnWide product;
    bnMulWide(product, a, b);

    // delta = 2^2048 - n. Since n has 2048 bits, this has 2047 bits,
    // comfortably below 2^2047.
    Bn delta;
    {
        Bn zero;
        bnSubRaw(delta, zero, n);
    }

    Bn remainder;
    for (int bit = static_cast<int>(kWideLimbs * 32) - 1; bit >= 0; --bit) {
        const uint32_t carry = remainder.limb[kLimbs - 1] >> 31;
        for (size_t i = kLimbs - 1; i > 0; --i) {
            remainder.limb[i] = (remainder.limb[i] << 1) | (remainder.limb[i - 1] >> 31);
        }
        remainder.limb[0] = (remainder.limb[0] << 1) | ((product.limb[bit / 32] >> (bit % 32)) & 1u);

        if (carry != 0) {
            Bn folded;
            bnAddRaw(folded, remainder, delta);
            remainder = folded;
        } else if (bnCompare(remainder, n) >= 0) {
            Bn reduced;
            bnSubRaw(reduced, remainder, n);
            remainder = reduced;
        }
    }
    r = remainder;
}

void bnExpMod(Bn& r, const Bn& baseIn, const Bn& exponent, const Bn& modulus) {
    Bn base = baseIn;
    while (bnCompare(base, modulus) >= 0) bnSubMod(base, base, modulus, modulus);
    Bn result;
    result.limb[0] = 1;
    while (bnCompare(result, modulus) >= 0) bnSubMod(result, result, modulus, modulus);

    bool started = false;
    for (int bit = static_cast<int>(kLimbs * 32) - 1; bit >= 0; --bit) {
        const uint32_t e = (exponent.limb[bit / 32] >> (bit % 32)) & 1u;
        if (!started && e == 0) continue;
        started = true;
        bnMulMod(result, result, result, modulus);
        if (e) bnMulMod(result, result, base, modulus);
    }
    if (!started) {
        Bn one;
        one.limb[0] = 1;
        r = one;
        return;
    }
    r = result;
}

Bn bnFromVector(const std::vector<uint8_t>& bytes) {
    if (bytes.empty()) return Bn{};
    return bnFromBigEndian(bytes.data(), bytes.size());
}

std::vector<uint8_t> bnToVector(const Bn& a, size_t len) { return bnToBigEndian(a, len); }

Bn bnGroupN() { return bnFromVector(srpGroupN()); }

Bn bnGroupG() {
    Bn g;
    g.limb[0] = srpGroupG();
    return g;
}

Bytes64 sha512Of(const std::vector<uint8_t>& data) {
    Bytes64 out{};
    const auto digest = Sha512::hash(data.data(), data.size());
    std::memcpy(out.data(), digest.data(), 64);
    return out;
}

/** u = H(PAD(A) | PAD(B)); k = H(N | g). Both < N by construction of H. */
Bn srpU(const std::vector<uint8_t>& A, const std::vector<uint8_t>& B) {
    Sha512 h;
    h.update(A.data(), A.size());
    h.update(B.data(), B.size());
    const auto digest = h.finish();
    return bnFromBigEndian(digest.data(), digest.size());
}

Bn srpK() {
    Sha512 h;
    const auto& n = srpGroupN();
    const uint8_t g = srpGroupG();
    h.update(n.data(), n.size());
    h.update(&g, 1);
    const auto digest = h.finish();
    return bnFromBigEndian(digest.data(), digest.size());
}

Bytes64 srpM1(const std::vector<uint8_t>& A, const std::vector<uint8_t>& B,
              const std::string& identity, const std::vector<uint8_t>& salt,
              const Bytes64& sessionKey) {
    const auto& n = srpGroupN();
    const uint8_t g = srpGroupG();
    const auto hN = Sha512::hash(n.data(), n.size());
    const auto hG = Sha512::hash(&g, 1);
    const auto hI = Sha512::hash(identity);
    uint8_t xorPad[64];
    for (int i = 0; i < 64; ++i) xorPad[i] = hN[i] ^ hG[i];

    Sha512 h;
    h.update(xorPad, sizeof(xorPad));
    h.update(hI.data(), hI.size());
    h.update(salt.data(), salt.size());
    h.update(A.data(), A.size());
    h.update(B.data(), B.size());
    h.update(sessionKey.data(), sessionKey.size());
    const auto digest = h.finish();
    Bytes64 out{};
    std::memcpy(out.data(), digest.data(), 64);
    return out;
}

}  // namespace

// ----------------------------------------------------------------- public API

const std::vector<uint8_t>& srpGroupN() {
    static const std::vector<uint8_t> n = fromHex(
        "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050"
        "A37329CBB4A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50"
        "E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE82918A9962F0B93B8"
        "55F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773B"
        "CA97B43A23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748"
        "544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB3786160279004E57AE6"
        "AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DBFBB6"
        "94B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73");
    return n;
}

uint8_t srpGroupG() { return 2; }

std::vector<uint8_t> bnExpMod(const std::vector<uint8_t>& base,
                              const std::vector<uint8_t>& exponent,
                              const std::vector<uint8_t>& modulus) {
    Bn r;
    bnExpMod(r, bnFromVector(base), bnFromVector(exponent), bnFromVector(modulus));
    return bnToVector(r, modulus.size());
}

std::vector<uint8_t> bnMulMod(const std::vector<uint8_t>& a,
                              const std::vector<uint8_t>& b,
                              const std::vector<uint8_t>& modulus) {
    Bn r;
    bnMulMod(r, bnFromVector(a), bnFromVector(b), bnFromVector(modulus));
    return bnToVector(r, modulus.size());
}

std::vector<uint8_t> bnAddMod(const std::vector<uint8_t>& a,
                              const std::vector<uint8_t>& b,
                              const std::vector<uint8_t>& modulus) {
    Bn r;
    bnAddMod(r, bnFromVector(a), bnFromVector(b), bnFromVector(modulus));
    return bnToVector(r, modulus.size());
}

std::vector<uint8_t> srpPrivateExponent(const std::string& identity,
                                        const std::string& password,
                                        const std::vector<uint8_t>& salt) {
    const auto inner = Sha512::hash(identity + ":" + password);
    Sha512 h;
    h.update(salt.data(), salt.size());
    h.update(inner.data(), inner.size());
    const auto xFull = h.finish();
    // x only needs to be < N; keeping all 64 hash bytes is fine because the
    // exponentiation reduces modulo p-1 internally? No: N is not prime, so we
    // use the full 512-bit exponent value and rely on g's order being large.
    return std::vector<uint8_t>(xFull.begin(), xFull.end());
}

std::vector<uint8_t> srpVerifier(const std::string& identity, const std::string& password,
                                 const std::vector<uint8_t>& salt) {
    const auto x = srpPrivateExponent(identity, password, salt);
    Bn v;
    bnExpMod(v, bnGroupG(), bnFromVector(x), bnGroupN());
    return bnToVector(v, 256);
}

void SrpClient::reset() {
    if (!a.empty()) secureZero(a.data(), a.size());
    if (!x.empty()) secureZero(x.data(), x.size());
    a.clear();
    x.clear();
    A.clear();
    salt.clear();
    identity.clear();
    secureZero(sessionKey.data(), sessionKey.size());
}

bool srpClientStart(const std::string& identity, const std::vector<uint8_t>& salt,
                    const std::vector<uint8_t>& x, const uint8_t random[32],
                    SrpClient& client) {
    if (random == nullptr || salt.empty() || x.empty()) return false;
    uint8_t padded[64] = {0};
    std::memcpy(padded, random, 32);
    const Bn a = bnFromBigEndian(padded, sizeof(padded));
    Bn A;
    bnExpMod(A, bnGroupG(), a, bnGroupN());

    client.reset();
    client.identity = identity;
    client.salt = salt;
    client.a = bnToVector(a, 64);
    client.x = x;
    client.A = bnToVector(A, 256);
    secureZero(padded, sizeof(padded));
    return true;
}

bool srpClientFinish(SrpClient& client, const std::vector<uint8_t>& serverB,
                     Bytes64& outProofM1) {
    if (serverB.size() != 256 || client.a.empty() || client.x.empty()) return false;
    const Bn n = bnGroupN();
    const Bn b = bnFromVector(serverB);
    if (bnIsZero(b) || bnCompare(b, n) >= 0) return false;

    const Bn aVal = bnFromVector(client.a);
    const Bn xVal = bnFromVector(client.x);
    const Bn u = srpU(client.A, serverB);
    if (bnIsZero(u)) return false;
    const Bn k = srpK();

    // S = (B - k * g^x)^(a + u*x) mod N.
    // The exponent lives modulo the group order. N is a safe prime, so its
    // group order is N-1; reducing the exponent modulo N (a different number)
    // would desynchronise client and server.
    Bn order;
    {
        Bn one;
        one.limb[0] = 1;
        bnSubRaw(order, n, one);
    }
    Bn gx;
    bnExpMod(gx, bnGroupG(), xVal, n);
    Bn kgx;
    bnMulMod(kgx, k, gx, n);
    Bn base;
    bnSubMod(base, b, kgx, n);
    Bn ux;
    bnMulMod(ux, u, xVal, order);
    Bn exponent;
    bnAddMod(exponent, ux, aVal, order);
    Bn s;
    bnExpMod(s, base, exponent, n);
    const auto sBytes = bnToVector(s, 256);

    // K = H(S), M1 = H(H(N)^H(g) | H(I) | salt | A | B | K)
    client.sessionKey = sha512Of(sBytes);
    outProofM1 = srpM1(client.A, serverB, client.identity, client.salt, client.sessionKey);
    return true;
}

bool srpServerProof(const std::string& identity, const std::vector<uint8_t>& salt,
                    const std::vector<uint8_t>& verifier,
                    const std::vector<uint8_t>& clientA,
                    const std::vector<uint8_t>& serverB,
                    const std::vector<uint8_t>& serverPrivateB,
                    Bytes64& outM1) {
    const Bn n = bnGroupN();
    const Bn A = bnFromVector(clientA);
    if (bnIsZero(A) || bnCompare(A, n) >= 0) return false;
    const Bn v = bnFromVector(verifier);
    const Bn bVal = bnFromVector(serverPrivateB);
    const Bn u = srpU(clientA, serverB);
    if (bnIsZero(u)) return false;

    // S = (A * v^u)^b mod N
    Bn vu;
    bnExpMod(vu, v, u, n);
    Bn base;
    bnMulMod(base, A, vu, n);
    Bn s;
    bnExpMod(s, base, bVal, n);
    const auto sBytes = bnToVector(s, 256);
    const Bytes64 sessionKey = sha512Of(sBytes);
    outM1 = srpM1(clientA, serverB, identity, salt, sessionKey);
    return true;
}

Bytes64 srpServerProofM2(const std::vector<uint8_t>& clientA,
                         const Bytes64& clientM1, const Bytes64& sessionKey) {
    Sha512 h;
    h.update(clientA.data(), clientA.size());
    h.update(clientM1.data(), clientM1.size());
    h.update(sessionKey.data(), sessionKey.size());
    const auto digest = h.finish();
    Bytes64 out{};
    std::memcpy(out.data(), digest.data(), 64);
    return out;
}

bool srpVerifyServerProof(const std::vector<uint8_t>& clientA,
                          const Bytes64& clientM1, const Bytes64& sessionKey,
                          const Bytes64& serverM2) {
    const Bytes64 expected = srpServerProofM2(clientA, clientM1, sessionKey);
    return constantTimeEquals(expected.data(), serverM2.data(), 64);
}

}  // namespace msgate
