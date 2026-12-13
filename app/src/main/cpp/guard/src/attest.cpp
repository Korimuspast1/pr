#include "mscan_gate/attest.h"

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include <unistd.h>

#include "mscan_gate/pin.generated.h"
#include "mscan_gate/sha256.h"
#include "mscan_gate/sha512.h"

namespace msgate {
namespace {

// 16 bytes exactly, no NUL terminator.
constexpr char kMagicText[16] = {'A', 'P', 'K', ' ', 'S', 'i', 'g', ' ',
                                'B', 'l', 'o', 'c', 'k', ' ', '4', '2'};
constexpr uint32_t kV2BlockId = 0x7109871au;
constexpr size_t kMaxBlockSize = 64u * 1024u * 1024u;

uint32_t readU32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
}

uint64_t readU64(const uint8_t* p) {
    return static_cast<uint64_t>(readU32(p)) | (static_cast<uint64_t>(readU32(p + 4)) << 32);
}

bool readAt(FILE* file, uint64_t offset, void* buffer, size_t size) {
    if (fseek(file, static_cast<long>(offset), SEEK_SET) != 0) return false;
    return fread(buffer, 1, size, file) == size;
}

/**
 * Finds the offset of the central directory by scanning backwards for the
 * End Of Central Directory record (0x06054b50). The APK Signing Block always
 * sits immediately before it.
 */
bool centralDirectoryOffset(FILE* file, uint64_t fileSize, uint64_t& outOffset) {
    const uint64_t maxScan = std::min<uint64_t>(fileSize, 0x10000 + 22);
    std::vector<uint8_t> tail(static_cast<size_t>(maxScan));
    if (!readAt(file, fileSize - maxScan, tail.data(), tail.size())) return false;
    if (tail.size() < 22) return false;
    for (size_t position = tail.size() - 22;; --position) {
        if (readU32(tail.data() + position) == 0x06054b50u) {
            outOffset = readU32(tail.data() + position + 16);
            return outOffset <= fileSize;
        }
        if (position == 0) break;
    }
    return false;
}

/**
 * Locates the v2 certificate of the first signer.
 *
 * Layout walked here (all lengths little-endian u32, per apksig):
 *   block: [size u64][pairs][size u64][magic 16]
 *   pair value -> signers sequence -> signer ->
 *     signed data -> [digests][certificates][attributes]
 * The certificate we want is the first item of the certificates sequence.
 */
bool firstCertificate(const std::string& apkPath, std::vector<uint8_t>& outCert) {
    FILE* file = std::fopen(apkPath.c_str(), "rb");
    if (file == nullptr) return false;
    bool ok = false;
    std::vector<uint8_t> block;
    do {
        if (fseek(file, 0, SEEK_END) != 0) break;
        const long fileSizeLong = ftell(file);
        if (fileSizeLong < 64) break;
        const auto fileSize = static_cast<uint64_t>(fileSizeLong);

        uint64_t cdOffset = 0;
        if (!centralDirectoryOffset(file, fileSize, cdOffset) || cdOffset < 32) break;

        uint8_t trailer[24];
        if (!readAt(file, cdOffset - sizeof(trailer), trailer, sizeof(trailer))) break;
        if (std::memcmp(trailer + 8, kMagicText, 16) != 0) break;

        const uint64_t blockSize = readU64(trailer);
        if (blockSize < 24 || blockSize > kMaxBlockSize || blockSize + 8 > cdOffset) break;
        const uint64_t blockStart = cdOffset - blockSize - 8;
        block.resize(static_cast<size_t>(blockSize));
        if (!readAt(file, blockStart, block.data(), block.size())) break;

        // blockSize counts everything except the leading size field, so the
        // buffer (blockSize bytes, read from the size field) holds:
        //   [8 lead][pairs][8 trailing size][8 of the 16 magic bytes]
        // which puts the end of the pairs at blockSize - 16.
        size_t cursor = 8;
        const size_t pairsEnd = block.size() - 16;
        bool found = false;
        while (cursor + 12 <= pairsEnd) {
            const uint64_t pairLength = readU64(block.data() + cursor);
            if (pairLength < 8 || cursor + 8 + pairLength > pairsEnd) break;
            const uint32_t pairId = readU32(block.data() + cursor + 8);
            const size_t pairEnd = cursor + 8 + static_cast<size_t>(pairLength);
            size_t inner = cursor + 12;
            cursor = pairEnd;
            if (pairId != kV2BlockId) continue;

            // signers: length-prefixed sequence, each signer length-prefixed
            if (inner + 8 > pairEnd) break;
            inner += 4;  // signers sequence length
            inner += 4;  // first signer length
            if (inner + 4 > pairEnd) break;
            const uint32_t signedDataLength = readU32(block.data() + inner);
            inner += 4;
            if (signedDataLength < 8 || inner + signedDataLength > pairEnd) break;
            const size_t signedDataEnd = inner + signedDataLength;

            const uint32_t digestsLength = readU32(block.data() + inner);
            inner += 4;
            if (inner + digestsLength > signedDataEnd) break;
            inner += digestsLength;

            if (inner + 4 > signedDataEnd) break;
            const uint32_t certsLength = readU32(block.data() + inner);
            inner += 4;
            if (inner + certsLength > signedDataEnd || certsLength < 4) break;
            const uint32_t certLength = readU32(block.data() + inner);
            inner += 4;
            if (certLength == 0 || inner + certLength > signedDataEnd) break;
            outCert.assign(block.begin() + static_cast<long>(inner),
                           block.begin() + static_cast<long>(inner + certLength));
            found = true;
            break;
        }
        ok = found;
    } while (false);
    std::fclose(file);
    return ok;
}

std::string readFile(const char* path) {
    FILE* file = std::fopen(path, "rb");
    if (file == nullptr) return {};
    std::string out;
    char buffer[4096];
    size_t read = 0;
    while ((read = fread(buffer, 1, sizeof(buffer), file)) > 0) out.append(buffer, read);
    std::fclose(file);
    return out;
}

}  // namespace

std::string currentApkPath() {
    char buffer[4096];
    const ssize_t length = ::readlink("/proc/self/exe", buffer, sizeof(buffer) - 1);
    if (length > 0) {
        buffer[length] = '\0';
        const std::string path(buffer);
        if (path.size() > 4 && path.compare(path.size() - 4, 4, ".apk") == 0) return path;
    }
    return {};
}

std::string apkSigningCertDigest(const std::string& apkPath) {
    if (apkPath.empty()) return {};
    std::vector<uint8_t> cert;
    if (!firstCertificate(apkPath, cert)) return {};
    const auto digest = Sha512::hash(cert.data(), cert.size());
    return toHex(digest.data(), digest.size());
}

bool isBeingTraced() {
    // TracerPid is 0 unless something (gdb, lldb, Frida's ptrace injector)
    // attached to us.
    const std::string status = readFile("/proc/self/status");
    const auto position = status.find("TracerPid:");
    if (position == std::string::npos) return false;
    size_t cursor = position + 10;
    while (cursor < status.size() && status[cursor] == ' ') ++cursor;
    long pid = 0;
    while (cursor < status.size() && status[cursor] >= '0' && status[cursor] <= '9') {
        pid = pid * 10 + (status[cursor] - '0');
        ++cursor;
    }
    return pid != 0;
}

bool hasHookFramework() {
    const std::string maps = readFile("/proc/self/maps");
    if (maps.empty()) return false;
    static const char* kNeedles[] = {
        "libxposed",       "liblsposed",     "lsposed",      "frida",
        "libfrida",        "substrate",      "libsubstrate", "edxposed",
        "libriru",         "rikka",          "libepic",      "epic.so",
        "pine.so",         "libpine",        "sandhook",     "libsandhook",
        "yahfa",           "libyahfa",       "whale",        "libwhale",
        "libgrim",         "lspatch",        "librezhook",
    };
    for (const char* needle : kNeedles) {
        if (maps.find(needle) != std::string::npos) return true;
    }
    return false;
}

bool hasRootArtifacts() {
    static const char* kPaths[] = {
        "/system/app/Superuser.apk",
        "/system/bin/su",
        "/sbin/su",
        "/su/bin/su",
        "/system/xbin/su",
        "/system/sd/xbin/su",
        "/system/bin/failsafe/su",
        "/data/local/su",
        "/data/local/bin/su",
        "/data/local/xbin/su",
        "/debug_ramdisk/su",
        "/sbin/.magisk",
        "/dev/.magisk",
        "/data/adb/magisk",
        "/data/adb/modules",
        "/data/adb/ksu",
        "/data/adb/ap",
    };
    for (const char* path : kPaths) {
        if (::access(path, F_OK) == 0) return true;
    }
    return false;
}

bool hasRootPackages() {
    // Presence of a root manager is not proof the *device* is rooted by itself,
    // but combined with a mismatched pin it is a strong Lucky-Patcher signal.
    // The check reads /proc/self/cmdline-adjacent state only, no PackageManager
    // round trip, so it stays inside the native layer.
    static const char* kPackages[] = {
        "com.topjohnwu.magisk",
        "com.koushikdutta.superuser",
        "com.noshufou.android.su",
        "eu.chainfire.supersu",
        "me.weishu.kernelsu",
        "com.kingouser.com",
        "com.saurik.substrate",
        "de.robv.android.xposed.installer",
        "org.lsposed.manager",
        "org.lsposed.lspatch",
        "io.github.lsposed.manager",
        "com.lucky.patcher",
        "ru.evbadger.panda",
    };
    // App data dirs live under /data/data on every supported release; the
    // per-package access() call is the only syscall made here (no Java, no
    // PackageManager round trip that Frida could hook).
    for (const char* package : kPackages) {
        const std::string marker = std::string("/data/data/") + package;
        if (::access(marker.c_str(), F_OK) == 0) return true;
    }
    return false;
}

namespace {

/** Implementation of the public apkSigningCertSha256() declared in attest.h. */
std::string certSha256Of(const std::string& apkPath) {
    if (apkPath.empty()) return {};
    std::vector<uint8_t> cert;
    if (!firstCertificate(apkPath, cert)) return {};
    return toHex32(Sha256::hash(cert.data(), cert.size()));
}

}  // namespace

std::string expectedPinnedCert() {
    if (!kPinValid) return {};
    const auto key = Sha256::hash(std::string("msgate/apk-pin/v1"));
    std::array<uint8_t, 32> digest{};
    for (size_t i = 0; i < digest.size(); ++i) digest[i] = kPinnedCertXor[i] ^ key[i];
    return toHex32(digest);
}

std::string apkSigningCertSha256(const std::string& apkPath) { return certSha256Of(apkPath); }

bool checkRuntimeIntegrity(const std::string& pinnedDigest, std::string& observedDigest,
                           bool& outTraced, bool& outHooked) {
    observedDigest = certSha256Of(currentApkPath());
    outTraced = isBeingTraced();
    outHooked = hasHookFramework();
    if (outTraced || outHooked) return false;

    // Compiled-in pin wins over the (client-controlled) stored value.
    const std::string expected = expectedPinnedCert();
    if (!expected.empty()) {
        if (observedDigest.size() != expected.size()) return false;
        // Constant-time compare: no branch layout that leaks a prefix match.
        return constantTimeEquals(reinterpret_cast<const uint8_t*>(observedDigest.data()),
                                  reinterpret_cast<const uint8_t*>(expected.data()),
                                  expected.size());
    }
    if (hasRootArtifacts() && !observedDigest.empty()) {
        // Root alone is not fatal for a genuine build, but it invalidates the
        // "trust on first use" decision, so do not record a pin here.
        return false;
    }
    // Empty digest = the APK has no v2 signature (rare on API 28+, but a
    // debug-side-load build can look like that) → let the caller pin it.
    if (pinnedDigest.empty() || observedDigest.empty()) return true;
    // The stored pin is only a tripwire: compare it in constant time so a
    // timing oracle cannot be used to recover it.
    if (pinnedDigest.size() != observedDigest.size()) return false;
    return constantTimeEquals(reinterpret_cast<const uint8_t*>(pinnedDigest.data()),
                              reinterpret_cast<const uint8_t*>(observedDigest.data()),
                              pinnedDigest.size());
}

}  // namespace msgate
