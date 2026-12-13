// Cryptographic binding between the licence guard and the scanner engine.
//
// A plain `bool isLicensed()` is a five-byte patch (`mov r0, #1`) away from
// being useless. Instead, guard hands out a *session ticket* only after
//  * the licence token verified against the server's Ed25519 key,
//  * the token's `device` field matched this device's key,
//  * the APK certificate pin matched, and
//  * no debugger / hook framework / root manager answered the probes.
//
// scanner_native redeems the ticket and receives a 32-byte session key
//     K = HKDF(secret = SHA-512(signature), salt = device key, info = "msgate/session/v1")
// which it uses to authenticate every integrated frame and to validate the
// finalised result. An APK that patches `isLicensed()` to `true` still has no
// genuine server signature, so the key it derives is unrelated to the one the
// licence was issued for and the frame chain fails.
//
// Tickets are single-use and expire after kTicketTtlSeconds; issuing requires
// a licensed, integrity-checked process.
#pragma once

#include <array>
#include <cstdint>
#include <string>

namespace msgate {

using SessionKey = std::array<uint8_t, 32>;

/** Seconds a ticket stays redeemable. */
constexpr int64_t kTicketTtlSeconds = 120;

/** Set once the startup integrity probe succeeded; cleared when it fails. */
void setIntegrityOk(bool ok);
bool integrityOk();

/**
 * K = HKDF-SHA512(SHA-512(signature)[0..32], salt = device public key,
 *                 info = "msgate/session/v1"), 32 bytes.
 * Exposed for tests and for the licence server tooling.
 */
bool deriveSessionKey(const std::string& licenceSignatureHex,
                      const std::string& devicePublicHex, SessionKey& out);

/**
 * Issues a single-use ticket for scanner_native. Empty when the process is not
 * licensed or the integrity probe has not passed.
 */
std::string issueSessionTicket();

/**
 * Redeems a ticket. Returns false for unknown, expired or already used
 * tickets, and when the process is no longer licensed.
 */
bool redeemSessionTicket(const std::string& ticket, SessionKey& out);

/** Test seam: overrides the clock used for ticket expiry. */
void setSessionClockForTests(int64_t (*clockSeconds)());
void resetSessionForTests();

}  // namespace msgate
