// Narrow ABI between libscanner_native and libscanner_guard.
//
// Keep this file tiny: it is the only guard header the scanner core includes,
// and every symbol in it is cheap to audit. The actual binding is
// cryptographic — no ticket, no session key, no scanning (session.h).
#pragma once

#include <array>
#include <cstdint>

namespace msgate {

/** True when a licence token verified and the integrity probes passed. */
bool isLicensed();

/** True when the startup integrity probe (pin, tracer, hooks, root) passed. */
bool integrityOk();

/**
 * Issues a single-use ticket, then immediately redeems it for the session key.
 * Returns false unless the process is licensed and unmodified.
 */
bool beginScannerSession(std::array<uint8_t, 32>& sessionKey);

/** Set by the startup probe; false latches the guard permanently shut. */
void setIntegrityOk(bool ok);

}  // namespace msgate
