// JNI bridge between com.scanner.app.nativebridge.NativeScanner and the native
// reconstruction core. All functions take an opaque `jlong` handle returned by
// createSession(); the handle owns a single ReconstructionSession, its preview
// mesh scratch buffers and the finalization progress state.

#include <android/log.h>
#include <jni.h>

#include <atomic>
#include <cmath>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "mscan_gate/attest.h"
#include "mscan_gate/guard_flags.h"
#include "mscan_gate/session.h"
#include "mscan_gate/sha512.h"  // secureZero
#include "mscan_gate/stream.h"

#include "mscan/export_manager.h"
#include "mscan/finalizer.h"
#include "mscan/keyframe_store.h"
#include "mscan/log.h"
#include "mscan/mesh.h"
#include "mscan/mesh_ops.h"
#include "mscan/point_cloud.h"
#include "mscan/reconstruction_session.h"
#include "mscan/splat_exporter.h"
#include "mscan/tsdf_volume.h"

namespace {

constexpr const char* kTag = "MonoScanNative";

void androidLogSink(int level, const char* tag, const char* message) {
    int prio = ANDROID_LOG_INFO;
    switch (level) {
        case mscan::kLogVerbose: prio = ANDROID_LOG_VERBOSE; break;
        case mscan::kLogDebug: prio = ANDROID_LOG_DEBUG; break;
        case mscan::kLogWarn: prio = ANDROID_LOG_WARN; break;
        case mscan::kLogError: prio = ANDROID_LOG_ERROR; break;
        default: prio = ANDROID_LOG_INFO; break;
    }
    __android_log_write(prio, tag, message);
}

// Keeps a stable C string pointer for the JNI-visible tag.
const char* kNativeTag = kTag;

struct SessionHandle {
    std::unique_ptr<mscan::ReconstructionSession> session;
    // Only a ticket from the guard can produce this key; every depth frame is
    // authenticated with it before the TSDF sees the data (see mscan_gate/stream.h).
    msgate::StreamKey sessionKey{};
    std::atomic<uint64_t> frameNonce{0};
    std::atomic<bool> keyValid{false};
    mscan::Mesh previewMesh;
    mscan::PointCloud radarCloud;
    std::mutex previewMutex;
    std::mutex radarMutex;
    std::atomic<int> finalizeStage{0};
    std::atomic<float> finalizeFraction{0.f};
    std::atomic<bool> finalizing{false};
};

SessionHandle* handleOf(jlong handle) {
    return reinterpret_cast<SessionHandle*>(static_cast<intptr_t>(handle));
}

void copyPose(JNIEnv* env, jfloatArray array, mscan::Pose& pose) {
    if (array == nullptr || env->GetArrayLength(array) < 16) {
        pose = mscan::Pose();
        return;
    }
    jfloat values[16];
    env->GetFloatArrayRegion(array, 0, 16, values);
    pose = mscan::Pose::fromMatrix4(values);
}

std::string toString(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string out(chars == nullptr ? "" : chars);
    if (chars != nullptr) env->ReleaseStringUTFChars(value, chars);
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void* reserved) {
    (void)vm;
    (void)reserved;
    mscan::setLogSink(&androidLogSink);
    __android_log_print(ANDROID_LOG_INFO, kNativeTag, "scanner_native loaded");
    return JNI_VERSION_1_6;
}

JNIEXPORT jlong JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_createSession(
    JNIEnv* env, jobject thiz, jstring sessionDirectory, jfloat voxelSize, jint gridDim,
    jfloat originX, jfloat originY, jfloat originZ) {
    (void)thiz;
    // Licence gate. The guard only issues a ticket after the token verified,
    // the certificate pin matched and the environment probes were clean, and
    // the ticket is the only way to obtain the frame key below. A repackaged
    // APK cannot patch its way past this: it would also have to forge an
    // Ed25519 signature from the licence server.
    auto* handle = new SessionHandle();
    if (!msgate::beginScannerSession(handle->sessionKey)) {
        delete handle;
        return 0;
    }
    handle->keyValid.store(true);

    mscan::SessionConfig config;
    config.sessionDirectory = toString(env, sessionDirectory);
    config.tsdf.voxelSize = voxelSize;
    config.tsdf.gridDim = gridDim;
    config.tsdf.origin = mscan::Vec3(originX, originY, originZ);
    // Truncation of 4 voxels trades a bit of noise for significantly cleaner
    // surfaces on phone-grade depth (ToF / stereo + ML).
    config.tsdf.truncationVoxels = 4.f;
    config.tsdf.maxDepth = 5.0f;
    handle->session = std::make_unique<mscan::ReconstructionSession>(config);
    return static_cast<jlong>(reinterpret_cast<intptr_t>(handle));
}

JNIEXPORT void JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_destroySession(JNIEnv* env, jobject thiz,
                                                               jlong handle) {
    (void)env;
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr) return;
    msgate::secureZero(h->sessionKey.data(), h->sessionKey.size());
    h->keyValid.store(false);
    delete h;
}

JNIEXPORT void JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_startSession(JNIEnv* env, jobject thiz,
                                                             jlong handle, jfloatArray pose,
                                                             jdouble timestampSeconds) {
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr) return;
    mscan::Pose p;
    copyPose(env, pose, p);
    h->session->start(p, timestampSeconds);
}

JNIEXPORT void JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_stopSession(JNIEnv* env, jobject thiz,
                                                            jlong handle) {
    (void)env;
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h != nullptr) h->session->stop();
}

/**
 * Hands out the next frame nonce. Kept as a separate call so Kotlin can seal
 * the buffer with the same counter value the engine will verify against.
 */
JNIEXPORT jlong JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_frameNonce(JNIEnv* env, jobject thiz, jlong handle) {
    (void)env;
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr || !h->keyValid.load(std::memory_order_acquire)) return -1;
    return static_cast<jlong>(h->frameNonce.fetch_add(1, std::memory_order_acq_rel));
}

/**
 * Authentication tag (32 bytes) over `count` floats of a depth buffer.
 *
 * Kotlin calls this before sealing so the engine can reject a buffer that was
 * modified between the two JNI calls (or replayed with another nonce). The key
 * never leaves this library.
 */
JNIEXPORT jbyteArray JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_frameTag(JNIEnv* env, jobject thiz, jlong handle,
                                                         jlong nonce, jfloatArray data,
                                                         jint count) {
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr || !h->keyValid.load(std::memory_order_acquire)) return nullptr;
    if (data == nullptr || count <= 0 || env->GetArrayLength(data) < count) return nullptr;

    std::vector<float> buffer(static_cast<size_t>(count));
    env->GetFloatArrayRegion(data, 0, count, buffer.data());
    const msgate::StreamKey key = h->sessionKey;
    const auto tag = msgate::streamTag(key, static_cast<uint64_t>(nonce), buffer.data(),
                                       buffer.size() * sizeof(float));
    msgate::secureZero(buffer.data(), buffer.size() * sizeof(float));

    jbyteArray out = env->NewByteArray(32);
    if (out != nullptr) {
        env->SetByteArrayRegion(out, 0, 32, reinterpret_cast<const jbyte*>(tag.data()));
    }
    return out;
}

/** Encrypts `count` floats in place (returns the ciphertext copy). */
JNIEXPORT jfloatArray JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_frameSeal(JNIEnv* env, jobject thiz, jlong handle,
                                                          jlong nonce, jfloatArray data,
                                                          jint count) {
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr || !h->keyValid.load(std::memory_order_acquire)) return nullptr;
    if (data == nullptr || count <= 0 || env->GetArrayLength(data) < count) return nullptr;

    std::vector<float> buffer(static_cast<size_t>(count));
    env->GetFloatArrayRegion(data, 0, count, buffer.data());
    const msgate::StreamKey key = h->sessionKey;
    msgate::streamXorFloats(key, static_cast<uint64_t>(nonce), buffer.data(), buffer.size());

    jfloatArray out = env->NewFloatArray(count);
    if (out != nullptr) env->SetFloatArrayRegion(out, 0, count, buffer.data());
    msgate::secureZero(buffer.data(), buffer.size() * sizeof(float));
    return out;
}

/**
 * Entry point behind NativeScanner.addDepthFrame(): the Kotlin wrapper has
 * already sealed the buffer and produced the tag with frameSeal()/frameTag().
 * Rejecting here means the frame never reaches the TSDF.
 */
JNIEXPORT jboolean JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_addDepthFrameSealed(
    JNIEnv* env, jobject thiz, jlong handle, jfloatArray depth, jint width, jint height,
    jfloat fx, jfloat fy, jfloat cx, jfloat cy, jfloatArray pose, jdouble timestampSeconds,
    jlong nonce, jbyteArray tag, jbyteArray rgba, jint colorWidth, jint colorHeight) {
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr || depth == nullptr) return JNI_FALSE;
    if (env->GetArrayLength(depth) < width * height) return JNI_FALSE;

    // Frames arrive encrypted and tagged (see NativeScanner.kt). Without the
    // ticket-derived key the keystream is wrong and integration would produce
    // garbage; the tag makes that failure explicit and cheap to detect.
    if (!h->keyValid.load(std::memory_order_acquire)) return JNI_FALSE;
    if (tag == nullptr || env->GetArrayLength(tag) != 32) return JNI_FALSE;
    if (nonce < 0) return JNI_FALSE;

    std::vector<float> depthCopy(static_cast<size_t>(width) * height);
    env->GetFloatArrayRegion(depth, 0, width * height, depthCopy.data());

    const msgate::StreamKey key = h->sessionKey;
    // Decrypt, then check the tag over the recovered plaintext: a buffer that
    // was altered between frameTag() and here produces a different plaintext
    // and is rejected before the TSDF ever sees it.
    msgate::streamXorFloats(key, static_cast<uint64_t>(nonce), depthCopy.data(),
                            depthCopy.size());
    std::array<uint8_t, 32> expected{};
    env->GetByteArrayRegion(tag, 0, 32, reinterpret_cast<jbyte*>(expected.data()));
    const auto actual = msgate::streamTag(key, static_cast<uint64_t>(nonce), depthCopy.data(),
                                          depthCopy.size() * sizeof(float));
    if (!msgate::streamTagEquals(expected, actual)) {
        msgate::secureZero(depthCopy.data(), depthCopy.size() * sizeof(float));
        return JNI_FALSE;
    }

    std::vector<uint8_t> color;
    const uint8_t* colorPtr = nullptr;
    if (rgba != nullptr && colorWidth > 0 && colorHeight > 0) {
        const jsize len = env->GetArrayLength(rgba);
        if (len >= colorWidth * colorHeight * 4) {
            color.resize(static_cast<size_t>(len));
            env->GetByteArrayRegion(rgba, 0, len, reinterpret_cast<jbyte*>(color.data()));
            colorPtr = color.data();
        }
    }

    mscan::Pose p;
    copyPose(env, pose, p);
    mscan::Intrinsics k{fx, fy, cx, cy};
    const bool ok = h->session->addDepthFrame(depthCopy.data(), width, height, k, p,
                                              timestampSeconds, colorPtr, colorWidth, colorHeight);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_addKeyframe(
    JNIEnv* env, jobject thiz, jlong handle, jbyteArray rgba, jint width, jint height, jfloat fx,
    jfloat fy, jfloat cx, jfloat cy, jfloatArray pose, jdouble timestampSeconds) {
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr || rgba == nullptr) return JNI_FALSE;
    const jsize len = env->GetArrayLength(rgba);
    if (len < width * height * 4) return JNI_FALSE;
    std::vector<uint8_t> pixels(static_cast<size_t>(len));
    env->GetByteArrayRegion(rgba, 0, len, reinterpret_cast<jbyte*>(pixels.data()));
    mscan::Pose p;
    copyPose(env, pose, p);
    mscan::Intrinsics k{fx, fy, cx, cy};
    return h->session->addKeyframe(pixels.data(), width, height, k, p, timestampSeconds)
               ? JNI_TRUE
               : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_addImu(JNIEnv* env, jobject thiz, jlong handle,
                                                       jdouble timestampSeconds, jfloat gx,
                                                       jfloat gy, jfloat gz, jfloat ax, jfloat ay,
                                                       jfloat az) {
    (void)env;
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr) return;
    mscan::ImuSample sample;
    sample.timestampSeconds = timestampSeconds;
    sample.angularVelocity = mscan::Vec3(gx, gy, gz);
    sample.linearAcceleration = mscan::Vec3(ax, ay, az);
    h->session->addImuSample(sample, timestampSeconds);
}

JNIEXPORT jfloatArray JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_hud(JNIEnv* env, jobject thiz, jlong handle) {
    (void)thiz;
    // Layout: coverage, volumeM3, frames, keyframes, points, surfaceVoxels, driftDeg,
    //         trackingQuality, elapsed, minX, minY, minZ, maxX, maxY, maxZ, hasData, voxelSize
    constexpr int kCount = 17;
    jfloat out[kCount] = {0};
    SessionHandle* h = handleOf(handle);
    if (h != nullptr) {
        const mscan::HudSnapshot hud = h->session->hud();
        out[0] = hud.coveragePercent;
        out[1] = hud.volumeCubicMetres;
        out[2] = static_cast<float>(hud.frameCount);
        out[3] = static_cast<float>(hud.keyframeCount);
        out[4] = static_cast<float>(hud.pointCount);
        out[5] = static_cast<float>(hud.surfaceVoxels);
        out[6] = hud.driftDegrees;
        out[7] = hud.trackingQuality;
        out[8] = hud.elapsedSeconds;
        out[9] = hud.boundsMin.x;
        out[10] = hud.boundsMin.y;
        out[11] = hud.boundsMin.z;
        out[12] = hud.boundsMax.x;
        out[13] = hud.boundsMax.y;
        out[14] = hud.boundsMax.z;
        out[15] = hud.hasData ? 1.f : 0.f;
        out[16] = hud.voxelSizeForUi;
    }
    jfloatArray result = env->NewFloatArray(kCount);
    if (result != nullptr) env->SetFloatArrayRegion(result, 0, kCount, out);
    return result;
}

JNIEXPORT jfloatArray JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_previewMesh(JNIEnv* env, jobject thiz,
                                                            jlong handle, jfloat voxelStride) {
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    std::vector<float> packed;
    if (h != nullptr) {
        std::lock_guard<std::mutex> lock(h->previewMutex);
        h->previewMesh.clear();
        if (h->session->buildPreviewMesh(h->previewMesh, voxelStride)) {
            const mscan::Mesh& mesh = h->previewMesh;
            const uint32_t vertexCount = static_cast<uint32_t>(mesh.positions.size());
            const uint32_t indexCount = static_cast<uint32_t>(mesh.indices.size());
            packed.reserve(2 + static_cast<size_t>(vertexCount) * 9 + indexCount);
            packed.push_back(static_cast<float>(vertexCount));
            packed.push_back(static_cast<float>(indexCount));
            for (uint32_t i = 0; i < vertexCount; ++i) {
                const mscan::Vec3& p = mesh.positions[i];
                const mscan::Vec3 n = mesh.hasNormals() ? mesh.normals[i] : mscan::Vec3(0, 1, 0);
                const mscan::Vec3 c = mesh.hasColors() ? mesh.colors[i] : mscan::Vec3(0.8f);
                packed.push_back(p.x);
                packed.push_back(p.y);
                packed.push_back(p.z);
                packed.push_back(n.x);
                packed.push_back(n.y);
                packed.push_back(n.z);
                packed.push_back(c.x);
                packed.push_back(c.y);
                packed.push_back(c.z);
            }
            for (size_t i = 0; i < mesh.indices.size(); ++i) {
                packed.push_back(static_cast<float>(mesh.indices[i]));
            }
        }
    }
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(packed.size()));
    if (result != nullptr && !packed.empty()) {
        env->SetFloatArrayRegion(result, 0, static_cast<jsize>(packed.size()), packed.data());
    }
    return result;
}

JNIEXPORT jfloatArray JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_radarCloud(JNIEnv* env, jobject thiz,
                                                           jlong handle, jint maxPoints) {
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    std::vector<float> packed;
    if (h != nullptr) {
        std::lock_guard<std::mutex> lock(h->radarMutex);
        h->radarCloud.clear();
        h->session->buildRadarCloud(h->radarCloud, static_cast<size_t>(maxPoints));
        const mscan::PointCloud& cloud = h->radarCloud;
        packed.reserve(1 + cloud.size() * 6);
        packed.push_back(static_cast<float>(cloud.size()));
        for (size_t i = 0; i < cloud.size(); ++i) {
            const mscan::Vec3& p = cloud.positions[i];
            const mscan::Vec3 c = i < cloud.colors.size() ? cloud.colors[i] : mscan::Vec3(0.5f);
            packed.push_back(p.x);
            packed.push_back(p.y);
            packed.push_back(p.z);
            packed.push_back(c.x);
            packed.push_back(c.y);
            packed.push_back(c.z);
        }
    }
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(packed.size()));
    if (result != nullptr && !packed.empty()) {
        env->SetFloatArrayRegion(result, 0, static_cast<jsize>(packed.size()), packed.data());
    }
    return result;
}

JNIEXPORT jboolean JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_writePointCloudPly(JNIEnv* env, jobject thiz,
                                                                   jlong handle, jstring path) {
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr || path == nullptr) return JNI_FALSE;
    return h->session->writeAccumulatedCloud(toString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jfloatArray JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_finalizeProgress(JNIEnv* env, jobject thiz,
                                                                 jlong handle) {
    (void)thiz;
    jfloat out[2] = {0.f, 0.f};
    SessionHandle* h = handleOf(handle);
    if (h != nullptr) {
        out[0] = static_cast<float>(h->finalizeStage.load());
        out[1] = h->finalizeFraction.load();
    }
    jfloatArray result = env->NewFloatArray(2);
    if (result != nullptr) env->SetFloatArrayRegion(result, 0, 2, out);
    return result;
}

JNIEXPORT jboolean JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_finalizeScan(
    JNIEnv* env, jobject thiz, jlong handle, jstring outputDirectory, jstring baseName,
    jint formatsMask, jint targetTriangles, jint atlasSize, jboolean zipObj, jboolean switchToSplat) {
    (void)thiz;
    SessionHandle* h = handleOf(handle);
    if (h == nullptr) return JNI_FALSE;
    if (h->finalizing.exchange(true)) return JNI_FALSE;

    const std::string outDir = toString(env, outputDirectory);
    const std::string base = toString(env, baseName);

    h->finalizeStage.store(static_cast<int>(mscan::FinalizeStage::kMeshExtraction));
    h->finalizeFraction.store(0.f);

    std::lock_guard<std::mutex> lock(h->previewMutex);
    mscan::Mesh rawMesh;
    h->session->stop();
    if (!h->session->buildPreviewMesh(rawMesh)) {
        h->finalizeStage.store(static_cast<int>(mscan::FinalizeStage::kFailed));
        h->finalizing.store(false);
        return JNI_FALSE;
    }

    mscan::FinalizeOptions options;
    options.targetTriangles = static_cast<size_t>(std::max(1000, static_cast<int>(targetTriangles)));
    options.atlasSize = static_cast<int>(atlasSize);
    options.exportRequest.outputDirectory = outDir;
    options.exportRequest.baseName = base;
    options.exportRequest.formats = static_cast<uint32_t>(formatsMask);
    options.exportRequest.zipObjBundle = zipObj != JNI_FALSE;
    options.keyframes.clear();

    // Load keyframes in RAM-bounded batches for baking.
    const std::vector<uint32_t> ids = h->session->keyframeStore().ids();
    const std::string keyframeDir = h->session->config().sessionDirectory + "/keyframes";
    options.keyframes = mscan::loadKeyframesBatched(keyframeDir, ids, 8);

    if (switchToSplat != JNI_FALSE) {
        // Exporting a splat bundle requires the finished mesh, so it is added
        // after finalisation below.
    }

    mscan::Finalizer finalizer;
    const auto progress = [h](const mscan::FinalizeProgress& p) {
        h->finalizeStage.store(static_cast<int>(p.stage));
        h->finalizeFraction.store(p.fraction);
    };
    mscan::PointCloud cloud = h->session->accumulatedCloud();
    mscan::FinalizeResult result =
        finalizer.run(std::move(rawMesh), &cloud, std::move(options), progress, nullptr);

    if (result.success && switchToSplat != JNI_FALSE) {
        const std::string splatPath = outDir + "/" + base + "_splat.ply";
        mscan::SplatOptions splatOptions;
        mscan::writeSplatPly(result.mesh, result.texture, splatPath, splatOptions);
    }

    h->finalizeStage.store(static_cast<int>(result.success ? mscan::FinalizeStage::kDone
                                                           : mscan::FinalizeStage::kFailed));
    h->finalizeFraction.store(1.f);
    h->finalizing.store(false);
    return result.success ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_scanner_app_nativebridge_NativeScanner_nativeVersion(JNIEnv* env, jobject thiz) {
    (void)thiz;
    return env->NewStringUTF("MonoScan3D native core 1.0.0");
}

}  // extern "C"
