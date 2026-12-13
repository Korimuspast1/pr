# MonoScan 3D — licence guard

How a purchase is enforced, and why patching the APK does not unlock the app.

## 1. What is checked, and where

| Check | Layer | File |
|---|---|---|
| Ed25519 licence signature | C++ | `app/src/main/cpp/guard/src/license.cpp` |
| Token bound to the device key | C++ | `license.cpp` (`device` field) |
| APK signing-certificate pin | C++ | `guard/src/attest.cpp` + `pin.generated.h` |
| Debugger / hook / root probes | C++ | `attest.cpp` (`/proc`, `su`, Magisk paths) |
| Offline lease MAC | C++ | `engine.cpp` (`sealLease` / `openLease`) |
| Frame authentication | C++ | `guard/src/stream.cpp` + `jni_bridge.cpp` |
| Clock rollback | Kotlin + Keystore | `security/ClockGuard.kt` |
| TLS pinning to the licence server | Kotlin | `security/CertificatePinning.kt` |

The Kotlin side (`security/LicensingManager.kt`) is a *convenience* layer: it
renders the activation UI and stores the token. Every decision that actually
unlocks the scanner is taken in native code.

## 2. Why "patch `isPro` to `true`" fails

`NativeScanner.createSession` does not read a flag. It asks the guard for a
session ticket:

```
ScannerApplication -> LicensingManager -> GuardNative.nativeVerifyLicense()
                                              | Ed25519 + pin + probes
                                              v
                                       session key K  (only in .so)
                                              | ticket (single use, 120 s)
                                              v
NativeScanner.createSession -> beginScannerSession() -> K
                                              |
                              every depth frame: SHA-512 authentication tag
```

Without a genuine server signature there is no `K`, the tag check fails, and
the TSDF never integrates a frame — the scan finishes empty. Flipping a boolean
in smali gains nothing because the boolean is not consulted.

## 3. Repackaging (Lucky Patcher "rebuild & sign")

A patched APK is always signed with a different certificate. The guard hashes
the certificate from the APK Signing Block (SHA-256) and compares it with the
pin compiled in at build time:

```bash
# CI (release.yml) - pins the project keystore's certificate
python3 tools/license_server/gen_pin.py \
    --keystore release.jks --alias monoscan --storepass "$MONOSCAN_KEYSTORE_PASSWORD"

# or from a value you already know (Play App Signing certificate)
MONOSCAN_CERT_SHA256=<hex> ./gradlew :app:assembleRelease
```

The digest is XOR-masked in `pin.generated.h` so `strings libscanner_guard.so`
does not hand over the target. Attest also fails closed on a debugger
(`TracerPid`), Frida/Xposed/LSPosed/Substrate in `/proc/self/maps`, `su`
binaries and Magisk/KernelSU data dirs.

Builds without a pin (debug) use trust-on-first-use: the first launch records
the digest, and any later change — including "clear data then reinstall a
patched build" — is rejected because the device seed is gone.

## 4. Billing emulation

There is no Play Billing call in the decision path at all. The app is unlocked
by a licence token either pasted in (`LIC1.…`) or fetched over SRP-6a from the
licence server. Lucky Patcher's billing proxy therefore has nothing to patch;
its traffic interception is defeated separately by SPKI pinning
(`CertificatePinning.kt`, pins in `PINS`).

## 5. Clock rollback

`ClockGuard` seals `wall|uptime|counter` with the Android Keystore key on every
successful check. A rollback is detected across reboots (wall clock) and within
a boot session (uptime). Clearing app data wipes the anchor *and* the device
seed, which invalidates the stored token — a net loss for the attacker.

## 6. Issuing a licence

```bash
python3 tools/license_server/keygen.py --out private_keys.json
python3 tools/license_server/keygen.py --keystore private_keys.json \
    --write-header app/src/main/cpp/guard/include/mscan_gate/keys.generated.h
python3 tools/license_server/keygen.py --keystore private_keys.json \
    --sign-token --uid user@example.com --sku pro --exp 0 \
    --device <64-hex device public key from the activation screen>
```

`--exp 0` issues a perpetual licence. Keep `private_keys.json` on the server
only; `keys.generated.h` contains just the public key.

## 7. Test coverage

`tools/guard_tests` builds the exact sources that ship:

```bash
cmake -S tools/guard_tests -B build-guard && cmake --build build-guard -j
./build-guard/guard_tests      # -> OK: all guard checks passed
```

Coverage: SHA-512/SHA-256 vectors, Ed25519 (RFC 8032), X25519, SRP-6a,
licence parsing/tamper/expiry, lease sealing, APK signing-block parsing,
session-key derivation and ticket lifecycle.
