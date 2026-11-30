#include "mscan/keyframe_store.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <filesystem>
#include <fstream>

#include "mscan/log.h"

namespace mscan {
namespace {

constexpr const char* kTag = "KeyframeStore";
constexpr uint32_t kMagic = 0x3146524Bu;  // "KFR1" little endian

struct Header {
    uint32_t magic;
    uint32_t width;
    uint32_t height;
    float fx, fy, cx, cy;
    float pose[16];
    double timestamp;
    float exposure;
    uint32_t payloadBytes;
};

static_assert(sizeof(Header) == 4 + 4 + 4 + 16 + 64 + 8 + 4 + 4 + 4,
              "header layout");

void poseToMatrix(const Pose& pose, float* out) {
    for (int c = 0; c < 3; ++c) {
        for (int r = 0; r < 3; ++r) out[c * 4 + r] = pose.rotation(r, c);
    }
    out[3] = 0.f;
    out[7] = 0.f;
    out[11] = 0.f;
    out[12] = pose.translation.x;
    out[13] = pose.translation.y;
    out[14] = pose.translation.z;
    out[15] = 1.f;
}

}  // namespace

float poseRotationDegrees(const Pose& a, const Pose& b) {
    // angle = acos((trace(Ra^T Rb) - 1) / 2)
    const Mat3 rel = a.rotation.transposed() * b.rotation;
    const float trace = rel(0, 0) + rel(1, 1) + rel(2, 2);
    const float cosAngle = clampf((trace - 1.f) * 0.5f, -1.f, 1.f);
    return degrees(std::acos(cosAngle));
}

KeyframeStore::KeyframeStore(std::string directory) : directory_(std::move(directory)) {
    std::error_code ec;
    std::filesystem::create_directories(directory_, ec);
    if (ec) MSCAN_LOG_ERROR(kTag, "cannot create %s: %s", directory_.c_str(), ec.message().c_str());
}

std::string KeyframeStore::pathFor(uint32_t id) const {
    char name[32];
    std::snprintf(name, sizeof(name), "kf_%05u.kf", id);
    return (std::filesystem::path(directory_) / name).string();
}

bool KeyframeStore::write(const Keyframe& keyframe) {
    if (keyframe.rgba.size() != static_cast<size_t>(keyframe.width) * keyframe.height * 4u) {
        MSCAN_LOG_ERROR(kTag, "keyframe %u has inconsistent pixel buffer", keyframe.id);
        return false;
    }
    const std::string path = pathFor(keyframe.id);
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out) {
        MSCAN_LOG_ERROR(kTag, "cannot open %s", path.c_str());
        return false;
    }

    Header h{};
    h.magic = kMagic;
    h.width = static_cast<uint32_t>(keyframe.width);
    h.height = static_cast<uint32_t>(keyframe.height);
    h.fx = keyframe.intrinsics.fx;
    h.fy = keyframe.intrinsics.fy;
    h.cx = keyframe.intrinsics.cx;
    h.cy = keyframe.intrinsics.cy;
    poseToMatrix(keyframe.pose, h.pose);
    h.timestamp = keyframe.timestampSeconds;
    h.exposure = keyframe.exposure;
    h.payloadBytes = static_cast<uint32_t>(keyframe.rgba.size());

    out.write(reinterpret_cast<const char*>(&h), sizeof(h));
    out.write(reinterpret_cast<const char*>(keyframe.rgba.data()),
              static_cast<std::streamsize>(keyframe.rgba.size()));
    if (!out) return false;

    if (std::find(ids_.begin(), ids_.end(), keyframe.id) == ids_.end()) {
        ids_.push_back(keyframe.id);
    }
    return true;
}

bool KeyframeStore::readMetadata(uint32_t id, Keyframe& out) const {
    std::ifstream in(pathFor(id), std::ios::binary);
    if (!in) return false;
    Header h{};
    in.read(reinterpret_cast<char*>(&h), sizeof(h));
    if (!in || h.magic != kMagic) return false;
    out.id = id;
    out.width = static_cast<int>(h.width);
    out.height = static_cast<int>(h.height);
    out.intrinsics = Intrinsics{h.fx, h.fy, h.cx, h.cy};
    out.pose = Pose::fromMatrix4(h.pose);
    out.timestampSeconds = h.timestamp;
    out.exposure = h.exposure;
    out.filePath = pathFor(id);
    out.loaded = false;
    out.rgba.clear();
    return true;
}

bool KeyframeStore::read(uint32_t id, Keyframe& out) const {
    if (!readMetadata(id, out)) return false;
    std::ifstream in(out.filePath, std::ios::binary);
    if (!in) return false;
    Header h{};
    in.read(reinterpret_cast<char*>(&h), sizeof(h));
    if (!in) return false;
    out.rgba.resize(h.payloadBytes);
    in.read(reinterpret_cast<char*>(out.rgba.data()), static_cast<std::streamsize>(h.payloadBytes));
    if (!in) {
        out.rgba.clear();
        return false;
    }
    out.loaded = true;
    return true;
}

KeyframeDecision KeyframeStore::shouldCapture(const KeyframePolicy& policy, const Pose& last,
                                              const Pose& current, float secondsSinceLast) {
    KeyframeDecision decision;
    if (secondsSinceLast >= policy.maxTimeGapSeconds) {
        decision.capture = true;
        decision.reason = "time";
        return decision;
    }
    const float translation = (current.translation - last.translation).length();
    if (translation >= policy.minTranslation) {
        decision.capture = true;
        decision.reason = "translation";
        return decision;
    }
    if (poseRotationDegrees(last, current) >= policy.minRotationDeg) {
        decision.capture = true;
        decision.reason = "rotation";
        return decision;
    }
    return decision;
}

}  // namespace mscan
