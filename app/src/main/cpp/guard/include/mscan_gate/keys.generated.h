// Trust anchors for licence tokens.
//
// The placeholder below must be replaced by the output of
//   tools/license_server/keygen.py --write-header
// before shipping. It is a real, valid Ed25519 public key (so the code path is
// exercised in tests) but its matching secret is only known to the test suite.
#pragma once

#include <array>
#include <cstdint>

namespace msgate {

// Development anchor: private scalar = SHA-512("msgate-dev-seed")[0..32], clamped.
// This key is public knowledge and exists so the APK is testable out of the
// box. It MUST be replaced before a store build: run
//   python3 tools/license_server/keygen.py --write-header app/src/main/cpp/guard/include/mscan_gate/keys.generated.h
// with a random secret and keep the secret on the licence server only.
inline constexpr std::array<uint8_t, 32> kAnchor0 = {
    0x03, 0xf6, 0xc4, 0xc8, 0x82, 0x52, 0x0e, 0x41, 0x30, 0x94, 0x03, 0xae, 0xa5, 0x8d, 0x02, 0x54,
    0xca, 0x36, 0xbe, 0xa2, 0x0b, 0xdc, 0x38, 0xb9, 0x8e, 0x6c, 0xd4, 0xc2, 0xb8, 0xa6, 0x65, 0x47,
};

}  // namespace msgate
