// Minimal SRP-6a client (RFC 5054 2048-bit group, SHA-512).
//
// Purpose: the licence server never sees the subscriber password, and the
// device proves knowledge of it without sending anything replayable. The
// server issues a licence token only after a successful exchange, and the
// token is bound to the device key that signed the request.
//
// Only the client half lives in the app; the verifier stays on the server.
#pragma once

#include <array>
#include <cstdint>
#include <string>
#include <vector>

namespace msgate {

using Bytes32 = std::array<uint8_t, 32>;
using Bytes64 = std::array<uint8_t, 64>;

/** N and g of the RFC 5054 2048-bit group (N big-endian, 256 bytes). */
const std::vector<uint8_t>& srpGroupN();
uint8_t srpGroupG();

std::string toHex(const uint8_t* data, size_t size);
std::vector<uint8_t> fromHex(const std::string& hex);

/** x = H(salt | H(I ":" P)), the private verifier exponent. 32 bytes (mod N width). */
std::vector<uint8_t> srpPrivateExponent(const std::string& identity,
                                        const std::string& password,
                                        const std::vector<uint8_t>& salt);

/** v = g^x mod N, 256 bytes big-endian. Stored by the server per subscriber. */
std::vector<uint8_t> srpVerifier(const std::string& identity, const std::string& password,
                                 const std::vector<uint8_t>& salt);

/** Thin big-endian modular-arithmetic helpers (exposed for tooling and tests). */
std::vector<uint8_t> bnExpMod(const std::vector<uint8_t>& base,
                              const std::vector<uint8_t>& exponent,
                              const std::vector<uint8_t>& modulus);
std::vector<uint8_t> bnMulMod(const std::vector<uint8_t>& a,
                              const std::vector<uint8_t>& b,
                              const std::vector<uint8_t>& modulus);
std::vector<uint8_t> bnAddMod(const std::vector<uint8_t>& a,
                              const std::vector<uint8_t>& b,
                              const std::vector<uint8_t>& modulus);

/**
 * Everything needed for one exchange. Callers pass in the password-derived
 * exponent `x` (they already hold the password), so this module never stores
 * user credentials.
 */
struct SrpClient {
    std::string identity;
    std::vector<uint8_t> salt;
    std::vector<uint8_t> a;  // private ephemeral, big-endian
    std::vector<uint8_t> A;  // public ephemeral, 256 bytes
    std::vector<uint8_t> x;  // private exponent, wiped by reset()
    Bytes64 sessionKey{};

    void reset();
};

/**
 * Generates (a, A) for the server salt. `random` must provide 32 CSPRNG bytes.
 * `x` is the value returned by srpPrivateExponent().
 */
bool srpClientStart(const std::string& identity, const std::vector<uint8_t>& salt,
                    const std::vector<uint8_t>& x, const uint8_t random[32],
                    SrpClient& client);

/**
 * Consumes the server's B, derives K = SHA-512(S), returns the client proof
 * M1 = H(H(N) xor H(g) | H(I) | salt | A | B | K). Rejects B == 0 and B >= N.
 */
bool srpClientFinish(SrpClient& client, const std::vector<uint8_t>& serverB,
                     Bytes64& outProofM1);

/** Server-side expected M1, used by the tooling and the tests. */
bool srpServerProof(const std::string& identity, const std::vector<uint8_t>& salt,
                    const std::vector<uint8_t>& verifier,
                    const std::vector<uint8_t>& clientA,
                    const std::vector<uint8_t>& serverB,
                    const std::vector<uint8_t>& serverPrivateB,
                    Bytes64& outM1);

/** M2 = H(A | M1 | K): the server's proof back to the client. */
Bytes64 srpServerProofM2(const std::vector<uint8_t>& clientA,
                         const Bytes64& clientM1, const Bytes64& sessionKey);

/**
 * True when M2 proves the server holds the verifier (and therefore the
 * session key). A device that cannot get a valid M2 must not accept the
 * licence payload, which is what blocks a fake "licence server".
 */
bool srpVerifyServerProof(const std::vector<uint8_t>& clientA,
                          const Bytes64& clientM1, const Bytes64& sessionKey,
                          const Bytes64& serverM2);

}  // namespace msgate
