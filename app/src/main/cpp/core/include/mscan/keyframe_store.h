#pragma once
// Disk-backed keyframe storage used by the scanner.
//
// Keyframes are written as compact .kf files:
//   uint32 magic 'KFR1' | uint32 width | uint32 height | float fx,fy,cx,cy
//   float pose[16] | double timestamp | uint32 payloadBytes | payload (RGBA8)
// They are later reloaded by the finalizer to bake textures without holding a
// whole scan's worth of full-resolution frames in RAM.

#include <cstdint>
#include <string>
#include <vector>

#include "mscan/keyframe.h"

namespace mscan {

class KeyframeStore {
public:
    explicit KeyframeStore(std::string directory);

    // Persists a keyframe. The image vector may be released afterwards.
    bool write(const Keyframe& keyframe);

    // Loads a keyframe's metadata + pixels.
    bool read(uint32_t id, Keyframe& out) const;

    // Metadata only (no pixels).
    bool readMetadata(uint32_t id, Keyframe& out) const;

    std::vector<uint32_t> ids() const { return ids_; }
    size_t count() const { return ids_.size(); }
    void setIds(std::vector<uint32_t> ids) { ids_ = std::move(ids); }

    const std::string& directory() const { return directory_; }
    std::string pathFor(uint32_t id) const;

    // Automatic capture decision based on pose/motion thresholds.
    static KeyframeDecision shouldCapture(const KeyframePolicy& policy, const Pose& last,
                                          const Pose& current, float secondsSinceLast);

private:
    std::string directory_;
    std::vector<uint32_t> ids_;
};

// Rotation angle (degrees) between two poses.
float poseRotationDegrees(const Pose& a, const Pose& b);

}  // namespace mscan
