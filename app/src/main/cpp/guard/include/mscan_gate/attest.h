// Runtime integrity checks for the shipping APK.
//
// Purpose: Lucky-Patcher-style repackaging always ends with the APK signed by a
// *different* certificate (nobody has the release key), and dynamic patching
// (Xposed/LSPosed/Frida) needs an injected framework or a ptraced process.
// Both leave fingerprints this file can read without asking Java:
//
//   * the certificate inside the APK Signing Block, hashed with SHA-512 and
//     compared against a pin,
//   * /proc/self/status (TracerPid) and /proc/self/maps (hook frameworks).
//
// The checks are deliberately native: patching them means patching the .so,
// which is a different (and much harder) attack than flipping a Kotlin boolean.
#pragma once

#include <string>

namespace msgate {

/** Where the APK the process was started from lives; empty on failure. */
std::string currentApkPath();

/**
 * SHA-512 (hex) of the first certificate found in the APK Signing Block, i.e.
 * the identity of whoever signed this build. Empty when the block is missing
 * (pre-v2 APK) or unreadable.
 */
std::string apkSigningCertDigest(const std::string& apkPath);

/** True when a debugger/ptracer is attached to this process. */
bool isBeingTraced();

/** True when a known instrumentation framework is mapped into the process. */
bool hasHookFramework();

/** True when su binaries or Magisk artefacts are reachable from this app. */
bool hasRootArtifacts();

/** True when any known root-manager / patcher package has a data dir. */
bool hasRootPackages();

/** SHA-256 of the signing certificate, hex; empty when unavailable. */
std::string apkSigningCertSha256(const std::string& apkPath);

/** The pin compiled into the build (from pin.generated.h), hex or empty. */
std::string expectedPinnedCert();

/**
 * Runs every check. `pinnedDigest` (SHA-256 of the signing certificate, hex)
 * is compared against the compiled-in pin first; an empty pin means
 * trust-on-first-use and the observed digest is returned for the caller to
 * persist. Returns false when the process must not be trusted.
 */
bool checkRuntimeIntegrity(const std::string& pinnedDigest, std::string& observedDigest,
                           bool& outTraced, bool& outHooked);

}  // namespace msgate

