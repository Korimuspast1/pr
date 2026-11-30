#pragma once
// Keyframe model shared by the keyframe store and the texture baker.

#include <cstdint>
#include <string>
#include <vector>

#include "mscan/math3d.h"
#include "mscan/tsdf_volume.h"

namespace mscan {

// A captured high-resolution RGB frame locked to a tracking pose.
struct Keyframe {
    uint32_t id = 0;
    Pose pose;                       // camera-to-world at capture time
    Intrinsics intrinsics;           // in the keyframe image's resolution
    int width = 0;
    int height = 0;
    double timestampSeconds = 0.0;
    float exposure = 1.f;            // relative exposure vs. scan average
    std::vector<uint8_t> rgba;       // or stored on disk; see KeyframeStore
    std::string filePath;            // when backed by a file
    bool loaded = false;
};

// Trigger rules for automatic keyframes (Module A.3).
struct KeyframePolicy {
    float minTranslation = 0.15f;    // 15 cm
    float minRotationDeg = 15.f;     // 15 degrees
    float maxTimeGapSeconds = 2.5f;  // force a frame after this long
    int downscale = 2;               // RGB is usually 2x the depth resolution
};

struct KeyframeDecision {
    bool capture = false;
    const char* reason = "";         // "translation" | "rotation" | "time" | ""
};

}  // namespace mscan
