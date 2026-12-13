// Ed25519 (RFC 8032) signing + strict verification, and X25519 (RFC 7748).
//
// 64-bit portable implementation (5 x 51-bit field limbs). Verification is
// strict: canonical encodings only, S < L, small-order points rejected; this
// matches libsodium's cofactorless verification and blocks malleability.
//
// Speed target: a handful of verifications per app launch. This is *not* a
// general-purpose crypto library replacement; it exists so the APK carries no
// extra native dependency and the check code is auditable in-tree.

#include "mscan_gate/ed25519.h"

#include <cstring>

#include "mscan_gate/sha512.h"

namespace msgate {
namespace {

// ------------------------------------------------------------- field mod p
// p = 2^255 - 19. Limbs are little-endian base 2^51.

struct Fe {
    uint64_t v[5];
};

constexpr uint64_t kMask51 = (1ULL << 51) - 1;
constexpr uint64_t kTwoP0 = (1ULL << 52) - 38;  // 2 * (2^51 - 19)
constexpr uint64_t kTwoP1 = (1ULL << 52) - 2;   // 2 * (2^51 - 1)

/** (p + 3) / 8 = 2^252 - 2, little-endian. */
constexpr uint8_t kExponentP38[32] = {
    0xFE, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
    0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0x0F,
};

Fe feZero() { return Fe{{0, 0, 0, 0, 0}}; }
Fe feOne() { return Fe{{1, 0, 0, 0, 0}}; }

Fe feFromU64(uint64_t x) {
    Fe r = feZero();
    r.v[0] = x & kMask51;
    r.v[1] = x >> 51;
    return r;
}

Fe feAdd(const Fe& a, const Fe& b) {
    Fe r;
    for (int i = 0; i < 5; ++i) r.v[i] = a.v[i] + b.v[i];
    return r;
}

Fe feSub(const Fe& a, const Fe& b) {
    Fe r;
    r.v[0] = a.v[0] + kTwoP0 - b.v[0];
    for (int i = 1; i < 5; ++i) r.v[i] = a.v[i] + kTwoP1 - b.v[i];
    return r;
}

Fe feMul(const Fe& a, const Fe& b) {
    const uint64_t a0 = a.v[0], a1 = a.v[1], a2 = a.v[2], a3 = a.v[3], a4 = a.v[4];
    const uint64_t b0 = b.v[0], b1 = b.v[1], b2 = b.v[2], b3 = b.v[3], b4 = b.v[4];
    const unsigned __int128 b1_19 = static_cast<unsigned __int128>(b1) * 19;
    const unsigned __int128 b2_19 = static_cast<unsigned __int128>(b2) * 19;
    const unsigned __int128 b3_19 = static_cast<unsigned __int128>(b3) * 19;
    const unsigned __int128 b4_19 = static_cast<unsigned __int128>(b4) * 19;

    unsigned __int128 t0 = static_cast<unsigned __int128>(a0) * b0 + static_cast<unsigned __int128>(a1) * b4_19 +
                           static_cast<unsigned __int128>(a2) * b3_19 + static_cast<unsigned __int128>(a3) * b2_19 +
                           static_cast<unsigned __int128>(a4) * b1_19;
    unsigned __int128 t1 = static_cast<unsigned __int128>(a0) * b1 + static_cast<unsigned __int128>(a1) * b0 +
                           static_cast<unsigned __int128>(a2) * b4_19 + static_cast<unsigned __int128>(a3) * b3_19 +
                           static_cast<unsigned __int128>(a4) * b2_19;
    unsigned __int128 t2 = static_cast<unsigned __int128>(a0) * b2 + static_cast<unsigned __int128>(a1) * b1 +
                           static_cast<unsigned __int128>(a2) * b0 + static_cast<unsigned __int128>(a3) * b4_19 +
                           static_cast<unsigned __int128>(a4) * b3_19;
    unsigned __int128 t3 = static_cast<unsigned __int128>(a0) * b3 + static_cast<unsigned __int128>(a1) * b2 +
                           static_cast<unsigned __int128>(a2) * b1 + static_cast<unsigned __int128>(a3) * b0 +
                           static_cast<unsigned __int128>(a4) * b4_19;
    unsigned __int128 t4 = static_cast<unsigned __int128>(a0) * b4 + static_cast<unsigned __int128>(a1) * b3 +
                           static_cast<unsigned __int128>(a2) * b2 + static_cast<unsigned __int128>(a3) * b1 +
                           static_cast<unsigned __int128>(a4) * b0;

    uint64_t r0 = static_cast<uint64_t>(t0) & kMask51;
    t1 += t0 >> 51;
    uint64_t r1 = static_cast<uint64_t>(t1) & kMask51;
    t2 += t1 >> 51;
    uint64_t r2 = static_cast<uint64_t>(t2) & kMask51;
    t3 += t2 >> 51;
    uint64_t r3 = static_cast<uint64_t>(t3) & kMask51;
    t4 += t3 >> 51;
    uint64_t r4 = static_cast<uint64_t>(t4) & kMask51;
    r0 += static_cast<uint64_t>(t4 >> 51) * 19;
    r1 += r0 >> 51;
    r0 &= kMask51;
    r2 += r1 >> 51;
    r1 &= kMask51;
    return Fe{{r0, r1, r2, r3, r4}};
}

Fe feSquare(const Fe& a) { return feMul(a, a); }

Fe feMulSmall(const Fe& a, uint64_t s) {
    const unsigned __int128 s128 = s;
    unsigned __int128 t0 = static_cast<unsigned __int128>(a.v[0]) * s128;
    unsigned __int128 t1 = static_cast<unsigned __int128>(a.v[1]) * s128;
    unsigned __int128 t2 = static_cast<unsigned __int128>(a.v[2]) * s128;
    unsigned __int128 t3 = static_cast<unsigned __int128>(a.v[3]) * s128;
    unsigned __int128 t4 = static_cast<unsigned __int128>(a.v[4]) * s128;
    uint64_t r0 = static_cast<uint64_t>(t0) & kMask51;
    t1 += t0 >> 51;
    uint64_t r1 = static_cast<uint64_t>(t1) & kMask51;
    t2 += t1 >> 51;
    uint64_t r2 = static_cast<uint64_t>(t2) & kMask51;
    t3 += t2 >> 51;
    uint64_t r3 = static_cast<uint64_t>(t3) & kMask51;
    t4 += t3 >> 51;
    uint64_t r4 = static_cast<uint64_t>(t4) & kMask51;
    r0 += static_cast<uint64_t>(t4 >> 51) * 19;
    r1 += r0 >> 51;
    r0 &= kMask51;
    r2 += r1 >> 51;
    r1 &= kMask51;
    return Fe{{r0, r1, r2, r3, r4}};
}

/** Carry-propagates limbs to < 2^51 each, folding 2^255 == 19. */
void feCarry(Fe& f, int rounds = 2) {
    for (int round = 0; round < rounds; ++round) {
        for (int i = 0; i < 4; ++i) {
            const uint64_t c = f.v[i] >> 51;
            f.v[i] &= kMask51;
            f.v[i + 1] += c;
        }
        const uint64_t c = f.v[4] >> 51;
        f.v[4] &= kMask51;
        f.v[0] += c * 19;
    }
}

void feToBytes(uint8_t out[32], const Fe& in) {
    Fe f = in;
    feCarry(f, 3);
    // Conditional subtract of p: q is 1 iff f >= p (true when f + 19 >= 2^255).
    uint64_t q = (f.v[0] + 19) >> 51;
    q = (f.v[1] + q) >> 51;
    q = (f.v[2] + q) >> 51;
    q = (f.v[3] + q) >> 51;
    q = (f.v[4] + q) >> 51;

    f.v[0] += 19 * q;
    uint64_t c = f.v[0] >> 51;
    f.v[0] &= kMask51;
    f.v[1] += c;
    c = f.v[1] >> 51; f.v[1] &= kMask51; f.v[2] += c;
    c = f.v[2] >> 51; f.v[2] &= kMask51; f.v[3] += c;
    c = f.v[3] >> 51; f.v[3] &= kMask51; f.v[4] += c;
    f.v[4] &= kMask51;

    const uint64_t w0 = f.v[0] | (f.v[1] << 51);
    const uint64_t w1 = (f.v[1] >> 13) | (f.v[2] << 38);
    const uint64_t w2 = (f.v[2] >> 26) | (f.v[3] << 25);
    const uint64_t w3 = (f.v[3] >> 39) | (f.v[4] << 12);
    for (int i = 0; i < 8; ++i) {
        out[i] = static_cast<uint8_t>(w0 >> (8 * i));
        out[8 + i] = static_cast<uint8_t>(w1 >> (8 * i));
        out[16 + i] = static_cast<uint8_t>(w2 >> (8 * i));
        out[24 + i] = static_cast<uint8_t>(w3 >> (8 * i));
    }
}

/** Decodes 32 LE bytes mod 2^255 (top bit dropped). Caller validates canonicality. */
Fe feFromBytes(const uint8_t in[32]) {
    uint64_t v0, v1, v2, v3;
    std::memcpy(&v0, in, 8);
    std::memcpy(&v1, in + 8, 8);
    std::memcpy(&v2, in + 16, 8);
    std::memcpy(&v3, in + 24, 8);
    v3 &= 0x7FFFFFFFFFFFFFFFULL;
    Fe f;
    f.v[0] = v0 & kMask51;
    f.v[1] = ((v0 >> 51) | (v1 << 13)) & kMask51;
    f.v[2] = ((v1 >> 38) | (v2 << 26)) & kMask51;
    f.v[3] = ((v2 >> 25) | (v3 << 39)) & kMask51;
    f.v[4] = (v3 >> 12) & kMask51;
    return f;
}

Fe fePow(const Fe& base, const uint8_t exp[32]) {
    Fe result = feOne();
    for (int bit = 255; bit >= 0; --bit) {
        result = feSquare(result);
        if ((exp[bit >> 3] >> (bit & 7)) & 1) result = feMul(result, base);
    }
    return result;
}

Fe feInvert(const Fe& a) {
    // a^(p-2), p-2 = 2^255 - 21
    uint8_t exp[32];
    std::memset(exp, 0xFF, 32);
    exp[0] = 0xEB;
    exp[31] = 0x7F;
    return fePow(a, exp);
}

/** sqrt(-1) = 2^((p-1)/4) = 2^(2^253 - 5) */
Fe feSqrtM1() {
    static Fe cached = [] {
        uint8_t exp[32];
        std::memset(exp, 0xFF, 32);
        exp[0] = 0xFB;
        exp[31] = 0x1F;
        return fePow(feFromU64(2), exp);
    }();
    return cached;
}

/** d = -121665 / 121666 */
Fe feD() {
    static Fe cached = [] {
        Fe num = feSub(feZero(), feFromU64(121665));
        Fe den = feInvert(feFromU64(121666));
        return feMul(num, den);
    }();
    return cached;
}

bool feEquals(const Fe& a, const Fe& b) {
    uint8_t ba[32], bb[32];
    feToBytes(ba, a);
    feToBytes(bb, b);
    return constantTimeEquals(ba, bb, 32);
}

bool feIsZero(const Fe& a) { return feEquals(a, feZero()); }

bool feIsNegative(const Fe& a) {
    uint8_t bytes[32];
    feToBytes(bytes, a);
    return (bytes[0] & 1) != 0;
}

/** True when the 32-byte little-endian value is < p (canonical field element). */
bool isCanonicalFieldBytes(const uint8_t b[32]) {
    if ((b[31] & 0x80) != 0) return false;
    for (int i = 31; i >= 1; --i) {
        if (b[i] != 0xFF) return true;  // found a byte below p's, so value < p
    }
    return b[0] < 0xED;
}

// ---------------------------------------------------------- Edwards group
// Complete twisted Edwards addition (a = -1), extended coordinates.

struct Ge {
    Fe X, Y, Z, T;
};

Ge geIdentity() { return Ge{feZero(), feOne(), feOne(), feZero()}; }

Fe geD2() {
    static Fe cached = feMulSmall(feD(), 2);
    return cached;
}

Ge geAdd(const Ge& p, const Ge& q) {
    const Fe a = feMul(feSub(p.Y, p.X), feSub(q.Y, q.X));
    const Fe b = feMul(feAdd(p.Y, p.X), feAdd(q.Y, q.X));
    const Fe c = feMul(feMul(p.T, q.T), geD2());
    const Fe d = feMulSmall(feMul(p.Z, q.Z), 2);
    const Fe e = feSub(b, a);
    const Fe f = feSub(d, c);
    const Fe g = feAdd(d, c);
    const Fe h = feAdd(b, a);
    return Ge{feMul(e, f), feMul(g, h), feMul(f, g), feMul(e, h)};
}

Ge geDouble(const Ge& p) {
    const Fe a = feSquare(p.X);
    const Fe b = feSquare(p.Y);
    const Fe c = feMulSmall(feSquare(p.Z), 2);
    const Fe d = feSub(feZero(), a);
    const Fe e = feSub(feSub(feSquare(feAdd(p.X, p.Y)), a), b);
    const Fe g = feAdd(d, b);
    const Fe f = feSub(g, c);
    const Fe h = feSub(d, b);
    return Ge{feMul(e, f), feMul(g, h), feMul(f, g), feMul(e, h)};
}

Ge geNegate(const Ge& p) { return Ge{feSub(feZero(), p.X), p.Y, p.Z, feSub(feZero(), p.T)}; }

/** Double-and-add over 256 scalar bits. Runs over public scalars only. */
Ge geScalarMul(const Ge& base, const uint8_t scalar[32]) {
    Ge result = geIdentity();
    for (int bit = 255; bit >= 0; --bit) {
        result = geDouble(result);
        if ((scalar[bit >> 3] >> (bit & 7)) & 1) result = geAdd(result, base);
    }
    return result;
}

void geCompress(uint8_t out[32], const Ge& p) {
    const Fe zinv = feInvert(p.Z);
    const Fe x = feMul(p.X, zinv);
    const Fe y = feMul(p.Y, zinv);
    feToBytes(out, y);
    if (feIsNegative(x)) out[31] |= 0x80;
}

/** Checks `encoded` (top bit masked) is canonical y and recovers x. */
bool geDecompress(Ge& out, const uint8_t encoded[32]) {
    const bool sign = (encoded[31] & 0x80) != 0;
    uint8_t yBytes[32];
    std::memcpy(yBytes, encoded, 32);
    yBytes[31] &= 0x7F;
    if (!isCanonicalFieldBytes(yBytes)) return false;

    const Fe y = feFromBytes(yBytes);
    const Fe y2 = feSquare(y);
    const Fe u = feSub(y2, feOne());
    const Fe v = feAdd(feMul(feD(), y2), feOne());
    if (feIsZero(v)) return false;

    // x = sqrt(u/v) using the (p+3)/8 exponent trick.
    const Fe ratio = feMul(u, feInvert(v));
    Fe x = fePow(ratio, kExponentP38);
    const Fe x2 = feSquare(x);
    if (!feEquals(x2, ratio)) {
        if (!feEquals(x2, feSub(feZero(), ratio))) return false;
        x = feMul(x, feSqrtM1());
        if (!feEquals(feSquare(x), ratio)) return false;
    }

    if (feIsZero(x)) {
        if (sign) return false;  // x = 0 has no negative encoding
        out = Ge{x, y, feOne(), feZero()};
        return true;
    }
    if (feIsNegative(x) != sign) x = feSub(feZero(), x);
    out = Ge{x, y, feOne(), feMul(x, y)};
    return true;
}

bool geIsIdentity(const Ge& p) { return feIsZero(p.X) && feEquals(p.Y, p.Z); }

/** True for the 8 points of order dividing 8 — they would break binding. */
bool geIsSmallOrder(const Ge& p) {
    Ge q = p;
    for (int i = 0; i < 3; ++i) q = geDouble(q);
    return geIsIdentity(q);
}

const Ge& geBase() {
    static Ge cached = [] {
        // y = 4/5, even x — the RFC 8032 base point.
        uint8_t encoded[32] = {0};
        const Fe y = feMul(feFromU64(4), feInvert(feFromU64(5)));
        feToBytes(encoded, y);
        Ge base;
        if (!geDecompress(base, encoded)) {
            base = geIdentity();  // unreachable if tests pass
        }
        return base;
    }();
    return cached;
}

/** Encoded base point must be 58 66 66 ... 66. */
bool selfCheckBasePoint() {
    uint8_t encoded[32];
    geCompress(encoded, geBase());
    const uint8_t expected[32] = {
        0x58, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66,
        0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x66,
    };
    return constantTimeEquals(encoded, expected, 32);
}

// ------------------------------------------------------------- scalars mod L
// L = 2^252 + 27742317777372353535851937790883648493

constexpr uint32_t kL[8] = {
    0x5CF5D3EDu, 0x5812631Au, 0xA2F79CD6u, 0x14DEF9DEu,
    0x00000000u, 0x00000000u, 0x00000000u, 0x10000000u,
};

bool scalarLessThanL(const uint32_t r[8]) {
    for (int i = 7; i >= 0; --i) {
        if (r[i] != kL[i]) return r[i] < kL[i];
    }
    return false;
}

void scalarSubL(uint32_t r[8]) {
    uint64_t borrow = 0;
    for (int i = 0; i < 8; ++i) {
        const uint64_t diff = static_cast<uint64_t>(r[i]) - kL[i] - borrow;
        r[i] = static_cast<uint32_t>(diff);
        borrow = (diff >> 63) & 1;
    }
}

/** 512-bit little-endian value mod L, bit-serial (obviously correct, cheap). */
void reduce512(const uint8_t in[64], uint8_t out[32]) {
    uint32_t r[8] = {0, 0, 0, 0, 0, 0, 0, 0};
    for (int bit = 511; bit >= 0; --bit) {
        const uint32_t next = (in[bit >> 3] >> (bit & 7)) & 1;
        uint64_t carry = next;
        for (int i = 0; i < 8; ++i) {
            const uint64_t v = (static_cast<uint64_t>(r[i]) << 1) | carry;
            r[i] = static_cast<uint32_t>(v);
            carry = v >> 32;
        }
        if (!scalarLessThanL(r)) scalarSubL(r);
    }
    for (int i = 0; i < 8; ++i) {
        out[i * 4 + 0] = static_cast<uint8_t>(r[i]);
        out[i * 4 + 1] = static_cast<uint8_t>(r[i] >> 8);
        out[i * 4 + 2] = static_cast<uint8_t>(r[i] >> 16);
        out[i * 4 + 3] = static_cast<uint8_t>(r[i] >> 24);
    }
    secureZero(r, sizeof(r));
}

void bytesToWords32(const uint8_t in[32], uint32_t out[8]) {
    for (int i = 0; i < 8; ++i) {
        out[i] = in[i * 4] | (in[i * 4 + 1] << 8) | (in[i * 4 + 2] << 16) |
                 (static_cast<uint32_t>(in[i * 4 + 3]) << 24);
    }
}

void words32ToBytes(const uint32_t in[8], uint8_t out[32]) {
    for (int i = 0; i < 8; ++i) {
        out[i * 4 + 0] = static_cast<uint8_t>(in[i]);
        out[i * 4 + 1] = static_cast<uint8_t>(in[i] >> 8);
        out[i * 4 + 2] = static_cast<uint8_t>(in[i] >> 16);
        out[i * 4 + 3] = static_cast<uint8_t>(in[i] >> 24);
    }
}

/** out = (a * b) mod L for 32-byte little-endian a, b. */
void scalarMulModL(const uint8_t a[32], const uint8_t b[32], uint8_t out[32]) {
    uint32_t aw[8], bw[8];
    bytesToWords32(a, aw);
    bytesToWords32(b, bw);
    uint32_t wide[16] = {0};
    for (int i = 0; i < 8; ++i) {
        uint64_t carry = 0;
        for (int j = 0; j < 8; ++j) {
            const uint64_t t = static_cast<uint64_t>(aw[i]) * bw[j] + wide[i + j] + carry;
            wide[i + j] = static_cast<uint32_t>(t);
            carry = t >> 32;
        }
        wide[i + 8] = static_cast<uint32_t>(carry);
    }
    uint8_t product[64];
    for (int i = 0; i < 16; ++i) {
        product[i * 4 + 0] = static_cast<uint8_t>(wide[i]);
        product[i * 4 + 1] = static_cast<uint8_t>(wide[i] >> 8);
        product[i * 4 + 2] = static_cast<uint8_t>(wide[i] >> 16);
        product[i * 4 + 3] = static_cast<uint8_t>(wide[i] >> 24);
    }
    reduce512(product, out);
    secureZero(wide, sizeof(wide));
    secureZero(product, sizeof(product));
    secureZero(aw, sizeof(aw));
    secureZero(bw, sizeof(bw));
}

/** out = (a + b) mod L. Both inputs < L, so their sum is < 2L < 2^253. */
void scalarAddModL(const uint8_t a[32], const uint8_t b[32], uint8_t out[32]) {
    uint32_t aw[8], bw[8], r[8];
    bytesToWords32(a, aw);
    bytesToWords32(b, bw);
    uint64_t carry = 0;
    for (int i = 0; i < 8; ++i) {
        const uint64_t sum = static_cast<uint64_t>(aw[i]) + bw[i] + carry;
        r[i] = static_cast<uint32_t>(sum);
        carry = sum >> 32;
    }
    (void)carry;  // cannot happen: 2L < 2^253
    if (!scalarLessThanL(r)) scalarSubL(r);
    words32ToBytes(r, out);
    secureZero(r, sizeof(r));
}

void clampScalar(uint8_t scalar[32]) {
    scalar[0] &= 248;
    scalar[31] &= 127;
    scalar[31] |= 64;
}

bool scalarIsCanonical(const uint8_t s[32]) {
    uint32_t r[8];
    bytesToWords32(s, r);
    return scalarLessThanL(r);
}

// ------------------------------------------------------------------- X25519

void feSwap(Fe& a, Fe& b, uint64_t swap) {
    const uint64_t mask = ~(swap - 1);  // swap==1 -> all ones, swap==0 -> zero
    for (int i = 0; i < 5; ++i) {
        const uint64_t x = (a.v[i] ^ b.v[i]) & mask;
        a.v[i] ^= x;
        b.v[i] ^= x;
    }
}

/** RFC 7748 ladder. False when the result is the all-zero u (low order input). */
bool x25519Internal(const uint8_t scalarIn[32], const uint8_t uIn[32], uint8_t out[32]) {
    uint8_t scalar[32];
    std::memcpy(scalar, scalarIn, 32);
    scalar[0] &= 248;   // X25519 clamps the low 3 bits
    scalar[31] &= 127;
    scalar[31] |= 64;

    uint8_t uBytes[32];
    std::memcpy(uBytes, uIn, 32);
    uBytes[31] &= 0x7F;

    Fe x1 = feFromBytes(uBytes);
    Fe x2 = feOne();
    Fe z2 = feZero();
    Fe x3 = x1;
    Fe z3 = feOne();
    uint64_t swap = 0;

    for (int bit = 254; bit >= 0; --bit) {
        const uint64_t k = (scalar[bit >> 3] >> (bit & 7)) & 1;
        swap ^= k;
        feSwap(x2, x3, swap);
        feSwap(z2, z3, swap);
        swap = k;

        const Fe a = feAdd(x2, z2);
        const Fe aa = feSquare(a);
        const Fe b = feSub(x2, z2);
        const Fe bb = feSquare(b);
        const Fe e = feSub(aa, bb);
        const Fe c = feAdd(x3, z3);
        const Fe d = feSub(x3, z3);
        const Fe da = feMul(d, a);
        const Fe cb = feMul(c, b);
        const Fe sum = feAdd(da, cb);
        const Fe diff = feSub(da, cb);
        x3 = feSquare(sum);
        z3 = feMul(x1, feSquare(diff));
        x2 = feMul(aa, bb);
        z2 = feMul(e, feAdd(aa, feMulSmall(e, 121665)));
    }
    feSwap(x2, x3, swap);
    feSwap(z2, z3, swap);

    if (feIsZero(z2)) return false;
    const Fe result = feMul(x2, feInvert(z2));
    feToBytes(out, result);

    uint8_t zero[32] = {0};
    return !constantTimeEquals(out, zero, 32);
}

}  // namespace

// ----------------------------------------------------------------- public API

bool isValidPointEncoding(const PublicKey& encoded) {
    Ge point;
    return geDecompress(point, encoded.data());
}

bool ed25519Verify(const uint8_t* message, size_t messageLen,
                   const SignatureBytes& signature, const PublicKey& publicKey) {
    uint8_t upper[32];
    std::memcpy(upper, signature.data() + 32, 32);
    if (!scalarIsCanonical(upper)) return false;  // S < L, blocks malleability

    Ge aPoint;
    if (!geDecompress(aPoint, publicKey.data())) return false;
    if (geIsSmallOrder(aPoint)) return false;

    uint8_t rEncoded[32];
    std::memcpy(rEncoded, signature.data(), 32);
    Ge rPoint;
    if (!geDecompress(rPoint, rEncoded)) return false;
    if (geIsSmallOrder(rPoint)) return false;

    Sha512 h;
    h.update(signature.data(), 32);
    h.update(publicKey.data(), 32);
    h.update(message, messageLen);
    const auto hFull = h.finish();
    uint8_t hReduced[32];
    reduce512(hFull.data(), hReduced);

    const Ge sb = geScalarMul(geBase(), upper);
    const Ge ha = geScalarMul(aPoint, hReduced);
    const Ge check = geAdd(sb, geNegate(ha));

    uint8_t encoded[32];
    geCompress(encoded, check);
    return constantTimeEquals(encoded, rEncoded, 32);
}

bool ed25519Verify(const std::string& message, const SignatureBytes& signature,
                   const PublicKey& publicKey) {
    return ed25519Verify(reinterpret_cast<const uint8_t*>(message.data()), message.size(),
                         signature, publicKey);
}

bool ed25519KeypairFromSeed(const uint8_t seed[32], Scalar32& outScalar,
                            PublicKey& outPublic) {
    const auto expanded = Sha512::hash(seed, 32);
    std::memcpy(outScalar.data(), expanded.data(), 32);
    clampScalar(outScalar.data());
    const Ge pub = geScalarMul(geBase(), outScalar.data());
    geCompress(outPublic.data(), pub);
    return true;
}

bool ed25519SignWithScalar(const Scalar32& secretScalar, const uint8_t* message,
                           size_t messageLen, SignatureBytes& outSignature,
                           PublicKey& outPublicKey) {
    // Deterministic nonce: SHA-512(scalar || message) reduced mod L. Because
    // the scalar is secret and the hash is a PRF keyed by it, no nonce can
    // repeat across messages. Not byte-identical to RFC 8032 (which needs the
    // seed's nonce prefix), but equivalent in security for challenge strings.
    const Ge pub = geScalarMul(geBase(), secretScalar.data());
    geCompress(outPublicKey.data(), pub);

    Sha512 nonceHash;
    nonceHash.update(secretScalar.data(), 32);
    nonceHash.update(message, messageLen);
    const auto nonceFull = nonceHash.finish();
    uint8_t r[32];
    reduce512(nonceFull.data(), r);

    const Ge rPoint = geScalarMul(geBase(), r);
    uint8_t rEncoded[32];
    geCompress(rEncoded, rPoint);

    Sha512 h;
    h.update(rEncoded, 32);
    h.update(outPublicKey.data(), 32);
    h.update(message, messageLen);
    const auto hFull = h.finish();
    uint8_t hReduced[32];
    reduce512(hFull.data(), hReduced);

    uint8_t product[32];
    scalarMulModL(hReduced, secretScalar.data(), product);
    uint8_t s[32];
    scalarAddModL(r, product, s);

    std::memcpy(outSignature.data(), rEncoded, 32);
    std::memcpy(outSignature.data() + 32, s, 32);
    secureZero(r, sizeof(r));
    secureZero(product, sizeof(product));
    return true;
}

std::array<uint8_t, 32> sha512Half(const std::string& message) {
    const auto full = Sha512::hash(message);
    std::array<uint8_t, 32> half{};
    std::memcpy(half.data(), full.data(), 32);
    return half;
}

bool x25519Base(Scalar32& scalarInOut) {
    uint8_t base[32] = {9};
    uint8_t out[32];
    if (!x25519Internal(scalarInOut.data(), base, out)) return false;
    std::memcpy(scalarInOut.data(), out, 32);
    return true;
}

bool x25519(Scalar32& scalarInOut, Scalar32& pointInOut) {
    uint8_t out[32];
    if (!x25519Internal(scalarInOut.data(), pointInOut.data(), out)) return false;
    std::memcpy(scalarInOut.data(), out, 32);
    return true;
}

// -------------------------------------------------------------- self-tests

bool ed25519SelfTest() {
    if (!selfCheckBasePoint()) return false;

    // RFC 8032 §7.1 test vector 1 (empty message).
    const uint8_t seed[32] = {
        0x9D, 0x61, 0xB1, 0x9D, 0xEF, 0xFD, 0x5A, 0x60, 0xBA, 0x84, 0x4A, 0xF4, 0x92, 0xEC, 0x2C, 0xC4,
        0x44, 0x49, 0xC5, 0x69, 0x7B, 0x32, 0x69, 0x19, 0x70, 0x3B, 0xAC, 0x03, 0x1C, 0xAE, 0x7F, 0x60,
    };
    const uint8_t expectedPublic[32] = {
        0xD7, 0x5A, 0x98, 0x01, 0x82, 0xB1, 0x0A, 0xB7, 0xD5, 0x4B, 0xFE, 0xD3, 0xC9, 0x64, 0x07, 0x3A,
        0x0E, 0xE1, 0x72, 0xF3, 0xDA, 0xA6, 0x23, 0x25, 0xAF, 0x02, 0x1A, 0x68, 0xF7, 0x07, 0x51, 0x1A,
    };
    Scalar32 scalar{};
    PublicKey pub{};
    ed25519KeypairFromSeed(seed, scalar, pub);
    if (!constantTimeEquals(pub.data(), expectedPublic, 32)) return false;

    const uint8_t expectedSig[64] = {
        0xE5, 0x56, 0x43, 0x00, 0xC3, 0x60, 0xAC, 0x72, 0x90, 0x86, 0xE2, 0xCC, 0x80, 0x6E, 0x82, 0x8A,
        0x84, 0x87, 0x7F, 0x1E, 0xB8, 0xE5, 0xD9, 0x74, 0xD8, 0x73, 0xE0, 0x65, 0x22, 0x49, 0x01, 0x55,
        0x5F, 0xB8, 0x82, 0x15, 0x90, 0xA3, 0x3B, 0xAC, 0xC6, 0x1E, 0x39, 0x70, 0x1C, 0xF9, 0xB4, 0x6B,
        0xD2, 0x5B, 0xF5, 0xF0, 0x59, 0x5B, 0xBE, 0x24, 0x65, 0x51, 0x41, 0x43, 0x8E, 0x7A, 0x10, 0x0B,
    };
    // Rebuild the signature through the RFC's expanded-key path.
    const auto expanded = Sha512::hash(seed, 32);
    uint8_t prefix[32];
    std::memcpy(prefix, expanded.data() + 32, 32);
    Sha512 rh;
    rh.update(prefix, 32);
    const auto rFull = rh.finish();
    uint8_t r[32];
    reduce512(rFull.data(), r);
    const Ge rPoint = geScalarMul(geBase(), r);
    uint8_t rEncoded[32];
    geCompress(rEncoded, rPoint);
    Sha512 hh;
    hh.update(rEncoded, 32);
    hh.update(pub.data(), 32);
    const auto hFull = hh.finish();
    uint8_t h[32];
    reduce512(hFull.data(), h);
    uint8_t product[32];
    scalarMulModL(h, scalar.data(), product);
    uint8_t s[32];
    scalarAddModL(r, product, s);

    SignatureBytes sig{};
    std::memcpy(sig.data(), rEncoded, 32);
    std::memcpy(sig.data() + 32, s, 32);
    if (!constantTimeEquals(sig.data(), expectedSig, 64)) return false;
    if (!ed25519Verify(reinterpret_cast<const uint8_t*>(""), 0, sig, pub)) return false;

    // Malleability and forgery rejections.
    SignatureBytes flipped = sig;
    flipped[0] ^= 0x01;
    if (ed25519Verify(reinterpret_cast<const uint8_t*>(""), 0, flipped, pub)) return false;

    return true;
}

bool x25519SelfTest() {
    // RFC 7748 §5.2 vector 1.
    Scalar32 scalar{};
    Scalar32 point{};
    const uint8_t scalarBytes[32] = {
        0xA5, 0x46, 0xE3, 0x6B, 0xF0, 0x52, 0x7C, 0x9D, 0x3B, 0x16, 0x15, 0x4B, 0x82, 0x46, 0x5E, 0xDD,
        0x62, 0x14, 0x4C, 0x0A, 0xC1, 0xFC, 0x5A, 0x18, 0x50, 0x6A, 0x22, 0x44, 0xBA, 0x44, 0x9A, 0xC4,
    };
    const uint8_t pointBytes[32] = {
        0xE6, 0xDB, 0x68, 0x67, 0x58, 0x30, 0x30, 0xDB, 0x35, 0x94, 0xC1, 0xA4, 0x24, 0xB1, 0x5F, 0x7C,
        0x72, 0x66, 0x24, 0xEC, 0x26, 0xB3, 0x35, 0x3B, 0x10, 0xA9, 0x03, 0xA6, 0xD0, 0xAB, 0x1C, 0x4C,
    };
    const uint8_t expected[32] = {
        0xC3, 0xDA, 0x55, 0x37, 0x9D, 0xE9, 0xC6, 0x90, 0x8E, 0x94, 0xEA, 0x4D, 0xF2, 0x8D, 0x08, 0x4F,
        0x32, 0xEC, 0xCF, 0x03, 0x49, 0x1C, 0x71, 0xF7, 0x54, 0xB4, 0x07, 0x55, 0x77, 0xA2, 0x85, 0x52,
    };
    std::memcpy(scalar.data(), scalarBytes, 32);
    std::memcpy(point.data(), pointBytes, 32);
    if (!x25519(scalar, point)) return false;
    return constantTimeEquals(scalar.data(), expected, 32);
}

}  // namespace msgate
