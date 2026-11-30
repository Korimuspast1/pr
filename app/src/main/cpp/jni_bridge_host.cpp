// Host-side stub of the JNI bridge: lets the CMake project configure outside
// Android and keeps the native/host symbol surface symmetric. It is never
// shipped in the APK (only jni_bridge.cpp is compiled for Android).

#include "mscan/finalizer.h"
#include "mscan/log.h"
#include "mscan/reconstruction_session.h"

namespace mscan {
namespace host {
// Mirrors the JNI entry points for tooling/tests that want to drive the session.
bool createAndProbe(const std::string& dir) {
    SessionConfig config;
    config.sessionDirectory = dir;
    ReconstructionSession session(config);
    return session.isScanning() == false;
}
}  // namespace host
}  // namespace mscan
