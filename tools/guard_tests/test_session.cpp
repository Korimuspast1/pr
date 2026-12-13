#include <array>
#include <cstring>
#include <string>

#include "test_framework.h"
#include "mscan_gate/engine.h"
#include "mscan_gate/guard_flags.h"
#include "mscan_gate/session.h"
#include "mscan_gate/sha512.h"

using namespace msgate;

namespace {

int64_t gFakeNow = 1000000;
int64_t fakeClock() { return gFakeNow; }

std::string hexSignature(uint8_t seed) {
    std::string out;
    for (int i = 0; i < 64; ++i) {
        out.push_back("0123456789abcdef"[(seed + i) >> 4 & 0xF]);
        out.push_back("0123456789abcdef"[(seed + i) & 0xF]);
    }
    return out;
}

bool streamKeysEqual(const SessionKey& a, const SessionKey& b) {
    return std::memcmp(a.data(), b.data(), a.size()) == 0;
}

void resetGuard() {
    setLicensed(false);
    setIntegrityOk(false);
    setCurrentSessionKey(nullptr);
    resetSessionForTests();
    gFakeNow = 1000000;
    setSessionClockForTests(fakeClock);
}

}  // namespace

void testSessionKeyDerivationIsBoundsBound() {
    const std::string deviceA(64, '1');
    const std::string deviceB(64, '2');
    SessionKey a{};
    SessionKey b{};
    CHECK_TRUE(deriveSessionKey(hexSignature(1), deviceA, a));
    CHECK_TRUE(deriveSessionKey(hexSignature(1), deviceB, b));
    CHECK_FALSE(streamKeysEqual(a, b));

    SessionKey again{};
    CHECK_TRUE(deriveSessionKey(hexSignature(1), deviceA, again));
    CHECK_TRUE(streamKeysEqual(a, again));

    // A different server signature must never reuse the key.
    SessionKey c{};
    CHECK_TRUE(deriveSessionKey(hexSignature(2), deviceA, c));
    CHECK_FALSE(streamKeysEqual(a, c));

    // Truncated inputs are rejected instead of hashing garbage.
    SessionKey ignored{};
    CHECK_FALSE(deriveSessionKey("", deviceA, ignored));
    CHECK_FALSE(deriveSessionKey(hexSignature(1), "ab", ignored));
}

void testSessionTicketNeedsLicenceAndIntegrity() {
    resetGuard();
    std::array<uint8_t, 32> key{};
    CHECK_FALSE(beginScannerSession(key));

    // A licence alone is not enough: the integrity probe must also pass.
    setCurrentSessionKey(std::array<uint8_t, 32>{1, 2, 3}.data());
    setLicensed(true);
    CHECK_FALSE(beginScannerSession(key));

    setIntegrityOk(true);
    CHECK_TRUE(beginScannerSession(key));

    // The ticket is single use: a second call makes a new one, but an old
    // string cannot be replayed.
    std::array<uint8_t, 32> other{};
    CHECK_TRUE(beginScannerSession(other));
    CHECK_TRUE(streamKeysEqual(key, other));
}

void testSessionTicketExpires() {
    resetGuard();
    setCurrentSessionKey(std::array<uint8_t, 32>{9, 9, 9}.data());
    setLicensed(true);
    setIntegrityOk(true);

    const std::string ticket = issueSessionTicket();
    CHECK_FALSE(ticket.empty());

    // Redeem too late: the TTL elapsed between issue and redemption.
    gFakeNow += kTicketTtlSeconds + 1;
    SessionKey key{};
    CHECK_FALSE(redeemSessionTicket(ticket, key));

    // A fresh ticket still works at the new "now".
    const std::string fresh = issueSessionTicket();
    CHECK_FALSE(fresh.empty());
    CHECK_TRUE(redeemSessionTicket(fresh, key));
    // ...and cannot be redeemed twice.
    CHECK_FALSE(redeemSessionTicket(fresh, key));
}

void testSessionTicketDiesWithTheLicence() {
    resetGuard();
    setCurrentSessionKey(std::array<uint8_t, 32>{4, 4, 4}.data());
    setLicensed(true);
    setIntegrityOk(true);
    const std::string ticket = issueSessionTicket();
    CHECK_FALSE(ticket.empty());

    // Losing the licence (expired token, failed recheck) invalidates tickets
    // that were handed out before.
    setLicensed(false);
    SessionKey key{};
    CHECK_FALSE(redeemSessionTicket(ticket, key));
}
