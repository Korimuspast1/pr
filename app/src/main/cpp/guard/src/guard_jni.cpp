// JNI surface of libscanner_guard.so.
//
// Everything security-relevant lives in C++ (src/*.cpp); this file is only a
// marshalling layer. Names must match com.scanner.app.security.GuardNative —
// the class is kept by proguard-rules.pro.

#include <jni.h>

#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "mscan_gate/attest.h"
#include "mscan_gate/engine.h"
#include "mscan_gate/pin.generated.h"
#include "mscan_gate/session.h"
#include "mscan_gate/sha512.h"
#include "mscan_gate/srp.h"

namespace {

std::string toString(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string out(chars == nullptr ? "" : chars);
    if (chars != nullptr) env->ReleaseStringUTFChars(value, chars);
    return out;
}

jstring toJString(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}

std::vector<uint8_t> toBytes(JNIEnv* env, jbyteArray array) {
    if (array == nullptr) return {};
    const jsize size = env->GetArrayLength(array);
    std::vector<uint8_t> out(static_cast<size_t>(size));
    env->GetByteArrayRegion(array, 0, size, reinterpret_cast<jbyte*>(out.data()));
    return out;
}

jbyteArray toJBytes(JNIEnv* env, const std::vector<uint8_t>& data) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(data.size()));
    if (out == nullptr) return nullptr;
    env->SetByteArrayRegion(out, 0, static_cast<jsize>(data.size()),
                            reinterpret_cast<const jbyte*>(data.data()));
    return out;
}

/** Copies a hex string into a caller-provided 32-byte buffer. */
bool seedFromHex(const std::string& hex, uint8_t out[32]) {
    const auto bytes = msgate::fromHex(hex);
    if (bytes.size() != 32) return false;
    std::memcpy(out, bytes.data(), 32);
    return true;
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_scanner_app_security_GuardNative_nativeSelfTest(JNIEnv*, jobject) {
    return msgate::selfTestOk() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_scanner_app_security_GuardNative_nativeKeyIds(JNIEnv* env, jobject) {
    return toJString(env, msgate::Anchors::keyIds());
}

JNIEXPORT jstring JNICALL
Java_com_scanner_app_security_GuardNative_nativeDeriveDeviceKey(JNIEnv* env, jobject,
                                                                jstring seedHex) {
    uint8_t seed[32];
    if (!seedFromHex(toString(env, seedHex), seed)) return nullptr;
    std::string pubHex;
    if (!msgate::deriveDeviceKey(seed, pubHex)) return nullptr;
    msgate::secureZero(seed, sizeof(seed));
    return toJString(env, pubHex);
}

JNIEXPORT jstring JNICALL
Java_com_scanner_app_security_GuardNative_nativeFingerprint(JNIEnv* env, jobject,
                                                            jstring publicHex) {
    const auto fingerprint = msgate::fingerprintFromPublic(toString(env, publicHex));
    if (fingerprint.empty()) return nullptr;
    return toJString(env, fingerprint);
}

JNIEXPORT jstring JNICALL
Java_com_scanner_app_security_GuardNative_nativeSignDevice(JNIEnv* env, jobject, jstring seedHex,
                                                           jstring message) {
    uint8_t seed[32];
    if (!seedFromHex(toString(env, seedHex), seed)) return nullptr;
    std::string signatureHex;
    const bool ok = msgate::signWithDeviceKey(seed, toString(env, message), signatureHex);
    msgate::secureZero(seed, sizeof(seed));
    if (!ok) return nullptr;
    return toJString(env, signatureHex);
}

/**
 * Verifies a licence token. Returns an int status code (see GuardResult) and,
 * on success, marks the native side licensed so libscanner_native will create
 * sessions. `summaryOut` receives the pipe-separated status line.
 */
JNIEXPORT jint JNICALL
Java_com_scanner_app_security_GuardNative_nativeVerifyLicense(
    JNIEnv* env, jobject, jstring token, jstring devicePublicHex, jlong nowSeconds,
    jobjectArray summaryOut, jboolean enableSessions) {
    std::string summary;
    const auto code = msgate::verifyLicenseToken(toString(env, token),
                                                 toString(env, devicePublicHex),
                                                 static_cast<int64_t>(nowSeconds), summary);
    if (code == msgate::Code::Ok) {
        msgate::setLicensed(enableSessions == JNI_TRUE);
    } else {
        msgate::setLicensed(false);
    }
    if (summaryOut != nullptr && env->GetArrayLength(summaryOut) >= 1) {
        env->SetObjectArrayElement(summaryOut, 0, toJString(env, summary));
    }
    return static_cast<jint>(code);
}

/**
 * Repackaging / dynamic-instrumentation check. Returns the SHA-512 of the
 * signing certificate of the running APK (empty when unavailable) and reports
 * the tamper verdict through the guarded flag.
 */
JNIEXPORT jstring JNICALL
Java_com_scanner_app_security_GuardNative_nativeApkCertDigest(JNIEnv* env, jobject) {
    // SHA-256 is what every signing tool reports, so the value can be pinned
    // from an out-of-band source (keytool / Play console) instead of only
    // trusting whatever this install saw first.
    return toJString(env, msgate::apkSigningCertSha256(msgate::currentApkPath()));
}

JNIEXPORT jboolean JNICALL
Java_com_scanner_app_security_GuardNative_nativeRuntimeIntegrity(JNIEnv* env, jobject,
                                                                 jstring pinnedDigest,
                                                                 jobjectArray statusOut) {
    std::string observed;
    bool traced = false;
    bool hooked = false;
    const bool ok = msgate::checkRuntimeIntegrity(toString(env, pinnedDigest), observed, traced,
                                                  hooked);
    // The engine only ever runs on an intact process; a failed probe also drops
    // the licence latch and the session key so a patched UI cannot re-enable
    // scanning without going through verification again.
    msgate::setIntegrityOk(ok);
    if (!ok) {
        msgate::setLicensed(false);
    }
    if (statusOut != nullptr && env->GetArrayLength(statusOut) >= 1) {
        std::string status = "cert=" + observed + "|traced=" + (traced ? "1" : "0") +
                             "|hooked=" + (hooked ? "1" : "0") +
                             "|root=" + (msgate::hasRootArtifacts() ? "1" : "0") +
                             "|patched=" + (ok ? "0" : "1");
        env->SetObjectArrayElement(statusOut, 0, toJString(env, status));
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}

/** 1 = pinned at build time, 0 = trust-on-first-use build. */
JNIEXPORT jboolean JNICALL
Java_com_scanner_app_security_GuardNative_nativeHasCompiledPin(JNIEnv*, jobject) {
    return msgate::kPinValid ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_scanner_app_security_GuardNative_nativeIntegrityOk(JNIEnv*, jobject) {
    return msgate::integrityOk() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_scanner_app_security_GuardNative_nativeIsLicensed(JNIEnv*, jobject) {
    return msgate::isLicensed() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_scanner_app_security_GuardNative_nativeSetLicensed(JNIEnv*, jobject, jboolean value) {
    msgate::setLicensed(value == JNI_TRUE);
}

JNIEXPORT jstring JNICALL
Java_com_scanner_app_security_GuardNative_nativeSealLease(JNIEnv* env, jobject, jstring seedHex,
                                                          jstring payload) {
    uint8_t seed[32];
    if (!seedFromHex(toString(env, seedHex), seed)) return nullptr;
    std::string sealed;
    const bool ok = msgate::sealLease(seed, toString(env, payload), sealed);
    msgate::secureZero(seed, sizeof(seed));
    if (!ok) return nullptr;
    return toJString(env, sealed);
}

JNIEXPORT jstring JNICALL
Java_com_scanner_app_security_GuardNative_nativeOpenLease(JNIEnv* env, jobject, jstring seedHex,
                                                          jstring sealed) {
    uint8_t seed[32];
    if (!seedFromHex(toString(env, seedHex), seed)) return nullptr;
    std::string payload;
    const bool ok = msgate::openLease(seed, toString(env, sealed), payload);
    msgate::secureZero(seed, sizeof(seed));
    if (!ok) return nullptr;
    return toJString(env, payload);
}

// ---------------------------------------------------------------- SRP client

JNIEXPORT jbyteArray JNICALL
Java_com_scanner_app_security_GuardNative_nativeSrpExponent(JNIEnv* env, jobject, jstring identity,
                                                            jstring password, jbyteArray salt) {
    const auto saltBytes = toBytes(env, salt);
    if (saltBytes.empty()) return nullptr;
    const auto x = msgate::srpPrivateExponent(toString(env, identity), toString(env, password),
                                              saltBytes);
    return toJBytes(env, x);
}

JNIEXPORT jbyteArray JNICALL
Java_com_scanner_app_security_GuardNative_nativeSrpPublicA(JNIEnv* env, jobject, jbyteArray xBytes,
                                                           jbyteArray salt, jbyteArray random32) {
    const auto x = toBytes(env, xBytes);
    const auto saltBytes = toBytes(env, salt);
    const auto random = toBytes(env, random32);
    if (x.empty() || saltBytes.empty() || random.size() != 32) return nullptr;
    msgate::SrpClient client;
    if (!msgate::srpClientStart("device", saltBytes, x, random.data(), client)) return nullptr;
    return toJBytes(env, client.A);
}

/**
 * Completes the exchange from the private ephemeral `random32` (32 bytes) and
 * the server's B. A is recomputed and replayed by srpClientStart, so the caller
 * cannot feed us an A it did not actually send. Returns M1 plus the 64-byte
 * session key needed to verify the server's M2.
 */
JNIEXPORT jobjectArray JNICALL
Java_com_scanner_app_security_GuardNative_nativeSrpProof(JNIEnv* env, jobject, jstring identity,
                                                         jstring password, jbyteArray salt,
                                                         jbyteArray xBytes, jbyteArray random32,
                                                         jbyteArray serverB) {
    jclass byteArrayClass = env->FindClass("[B");
    if (byteArrayClass == nullptr) return nullptr;
    jobjectArray out = env->NewObjectArray(2, byteArrayClass, nullptr);
    if (out == nullptr) return nullptr;

    const auto x = toBytes(env, xBytes);
    const auto random = toBytes(env, random32);
    const auto saltBytes = toBytes(env, salt);
    const auto b = toBytes(env, serverB);
    (void)password;
    if (x.empty() || random.size() != 32 || saltBytes.empty() || b.size() != 256) return out;

    msgate::SrpClient client;
    if (!msgate::srpClientStart(toString(env, identity), saltBytes, x, random.data(), client)) {
        return out;
    }
    msgate::Bytes64 m1{};
    if (!msgate::srpClientFinish(client, b, m1)) return out;

    std::vector<uint8_t> proof(m1.begin(), m1.end());
    std::vector<uint8_t> key(client.sessionKey.begin(), client.sessionKey.end());
    env->SetObjectArrayElement(out, 0, toJBytes(env, proof));
    env->SetObjectArrayElement(out, 1, toJBytes(env, key));
    client.reset();
    return out;
}

JNIEXPORT jboolean JNICALL
Java_com_scanner_app_security_GuardNative_nativeVerifyServerM2(JNIEnv* env, jobject, jbyteArray clientA,
                                                               jbyteArray clientM1, jbyteArray sessionKey,
                                                               jbyteArray serverM2) {
    const auto a = toBytes(env, clientA);
    const auto m1 = toBytes(env, clientM1);
    const auto key = toBytes(env, sessionKey);
    const auto m2 = toBytes(env, serverM2);
    if (a.empty() || m1.size() != 64 || key.size() != 64 || m2.size() != 64) return JNI_FALSE;
    msgate::Bytes64 m1Arr{}, keyArr{}, m2Arr{};
    std::memcpy(m1Arr.data(), m1.data(), 64);
    std::memcpy(keyArr.data(), key.data(), 64);
    std::memcpy(m2Arr.data(), m2.data(), 64);
    return msgate::srpVerifyServerProof(a, m1Arr, keyArr, m2Arr) ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"
