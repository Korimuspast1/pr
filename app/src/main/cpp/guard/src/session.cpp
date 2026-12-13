#include "mscan_gate/session.h"

#include <atomic>
#include <cstring>
#include <chrono>
#include <map>
#include <mutex>
#include <vector>

#include "mscan_gate/engine.h"
#include "mscan_gate/guard_flags.h"
#include "mscan_gate/sha512.h"

namespace msgate {
namespace {

std::atomic<bool> gIntegrityOk{false};
std::atomic<int64_t (*)()> gClock{nullptr};

int64_t nowSeconds() {
    const auto clock = gClock.load(std::memory_order_acquire);
    if (clock != nullptr) return clock();
    return std::chrono::duration_cast<std::chrono::seconds>(
               std::chrono::system_clock::now().time_since_epoch())
        .count();
}

struct Ticket {
    SessionKey key{};
    int64_t issuedAt = 0;
    bool used = false;
};

std::mutex& ticketMutex() {
    static std::mutex mutex;
    return mutex;
}

std::map<std::string, Ticket>& tickets() {
    static std::map<std::string, Ticket> store;
    return store;
}

/** Random 16-byte ticket id, hex. */
std::string newTicketId() {
    uint8_t raw[16];
    if (!randomBytes(raw, sizeof(raw))) return {};
    return toHex(raw, sizeof(raw));
}

}  // namespace

void setIntegrityOk(bool ok) { gIntegrityOk.store(ok, std::memory_order_seq_cst); }
bool integrityOk() { return gIntegrityOk.load(std::memory_order_seq_cst); }

bool deriveSessionKey(const std::string& licenceSignatureHex,
                      const std::string& devicePublicHex, SessionKey& out) {
    const auto signature = fromHex(licenceSignatureHex);
    const auto device = fromHex(devicePublicHex);
    if (signature.size() != 64 || device.size() != 32) return false;

    // secret = SHA-512(signature)[0..32]; the device key enters through the
    // HKDF info string so the two cannot be swapped for a substituted token.
    const auto digest = Sha512::hash(signature.data(), signature.size());
    std::array<uint8_t, 32> secret{};
    std::memcpy(secret.data(), digest.data(), secret.size());
    const std::string info = "msgate/session/v1|" + toHex(device.data(), device.size());
    const auto derived = hkdfExpand(secret, info, 32);
    secureZero(secret.data(), secret.size());
    if (derived.size() != 32) return false;
    for (size_t i = 0; i < 32; ++i) out[i] = derived[i];
    return true;
}

std::string issueSessionTicket() {
    if (!isLicensed() || !integrityOk()) return {};
    // The key is bound to the licence that unlocked this process.
    SessionKey key{};
    if (!currentSessionKey(key)) return {};
    std::lock_guard<std::mutex> lock(ticketMutex());
    const std::string id = newTicketId();
    if (id.empty()) return {};
    Ticket ticket;
    ticket.key = key;
    ticket.issuedAt = nowSeconds();
    tickets()[id] = ticket;
    // Keep the map small: drop everything older than the TTL.
    const int64_t cutoff = nowSeconds() - kTicketTtlSeconds;
    for (auto it = tickets().begin(); it != tickets().end();) {
        if (it->second.issuedAt < cutoff) {
            it = tickets().erase(it);
        } else {
            ++it;
        }
    }
    secureZero(key.data(), key.size());
    return id;
}

bool redeemSessionTicket(const std::string& ticket, SessionKey& out) {
    if (ticket.empty() || !isLicensed() || !integrityOk()) return false;
    std::lock_guard<std::mutex> lock(ticketMutex());
    const auto it = tickets().find(ticket);
    if (it == tickets().end()) return false;
    if (it->second.used) return false;
    if (nowSeconds() - it->second.issuedAt > kTicketTtlSeconds) {
        tickets().erase(it);
        return false;
    }
    it->second.used = true;
    out = it->second.key;
    tickets().erase(it);
    return true;
}

bool beginScannerSession(std::array<uint8_t, 32>& sessionKey) {
    const std::string ticket = issueSessionTicket();
    if (ticket.empty()) return false;
    const bool ok = redeemSessionTicket(ticket, sessionKey);
    secureZero(const_cast<char*>(ticket.data()), ticket.size());
    return ok;
}

void setSessionClockForTests(int64_t (*clockSeconds)()) { gClock.store(clockSeconds); }

void resetSessionForTests() {
    std::lock_guard<std::mutex> lock(ticketMutex());
    tickets().clear();
    gClock.store(nullptr);
}

}  // namespace msgate
