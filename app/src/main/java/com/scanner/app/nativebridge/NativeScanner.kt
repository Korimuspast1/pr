package com.scanner.app.nativebridge

/**
 * Thin JNI facade over `scanner_native` (app/src/main/cpp/jni_bridge.cpp).
 *
 * All methods are blocking and must be called from a background dispatcher
 * (`Dispatchers.Default` for depth frames, `Dispatchers.IO` for finalisation).
 * Poses are column-major 4x4 matrices in the ARCore convention
 * (`Pose.toMatrix` yields exactly this layout).
 */
@Suppress("TooManyFunctions")
object NativeScanner {

    init {
        System.loadLibrary("scanner_native")
    }

    /** Returns an opaque handle or 0 on failure. */
    external fun createSession(
        sessionDirectory: String,
        voxelSize: Float,
        gridDim: Int,
        originX: Float,
        originY: Float,
        originZ: Float,
    ): Long

    external fun destroySession(handle: Long)

    external fun startSession(handle: Long, pose: FloatArray, timestampSeconds: Double)

    external fun stopSession(handle: Long)

    /**
     * Encrypts one depth frame for the session key that only the guard can
     * issue, then hands it to the engine.
     *
     * The keystream construction lives in `GuardNative`/C++ (`msgate/stream.h`);
     * a repackaged APK has no valid licence signature, so it cannot derive the
     * key and every frame it sends is rejected by the tag check.
     *
     * @param depth metres, width*height, 0 = invalid
     * @param rgba optional RGBA8 at colorWidth x colorHeight for voxel colouring
     */
    fun addDepthFrame(
        handle: Long,
        depth: FloatArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float,
        cx: Float,
        cy: Float,
        pose: FloatArray,
        timestampSeconds: Double,
        rgba: ByteArray?,
        colorWidth: Int,
        colorHeight: Int,
    ): Boolean {
        val nonce = frameNonce(handle)
        if (nonce < 0) return false
        val tag = frameTag(handle, nonce, depth, width * height) ?: return false
        val sealed = frameSeal(handle, nonce, depth, width * height) ?: return false
        return addDepthFrameSealed(
            handle = handle,
            depth = sealed,
            width = width,
            height = height,
            fx = fx,
            fy = fy,
            cx = cx,
            cy = cy,
            pose = pose,
            timestampSeconds = timestampSeconds,
            nonce = nonce,
            tag = tag,
            rgba = rgba,
            colorWidth = colorWidth,
            colorHeight = colorHeight,
        )
    }

    /** Monotonic per-session nonce, allocated by the engine. */
    private external fun frameNonce(handle: Long): Long

    /** 32-byte authentication tag over the plaintext frame. */
    private external fun frameTag(handle: Long, nonce: Long, depth: FloatArray, count: Int): ByteArray?

    /** Encrypts the frame for `nonce`; the key stays inside scanner_native. */
    private external fun frameSeal(handle: Long, nonce: Long, depth: FloatArray, count: Int): FloatArray?

    private external fun addDepthFrameSealed(
        handle: Long,
        depth: FloatArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float,
        cx: Float,
        cy: Float,
        pose: FloatArray,
        timestampSeconds: Double,
        nonce: Long,
        tag: ByteArray,
        rgba: ByteArray?,
        colorWidth: Int,
        colorHeight: Int,
    ): Boolean

    external fun addKeyframe(
        handle: Long,
        rgba: ByteArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float,
        cx: Float,
        cy: Float,
        pose: FloatArray,
        timestampSeconds: Double,
    ): Boolean

    external fun addImu(
        handle: Long,
        timestampSeconds: Double,
        gx: Float,
        gy: Float,
        gz: Float,
        ax: Float,
        ay: Float,
        az: Float,
    )

    /** 17 floats: see HudSnapshot.fromNative(). */
    external fun hud(handle: Long): FloatArray

    /**
     * Packed preview mesh: `[vertexCount, indexCount, (px,py,pz,nx,ny,nz,r,g,b)*, indices*]`.
     * Triangle indices are stored as floats and must be converted back to ints.
     */
    external fun previewMesh(handle: Long, voxelStride: Float): FloatArray

    /** Packed radar cloud: `[pointCount, (x,y,z,r,g,b)*]`. */
    external fun radarCloud(handle: Long, maxPoints: Int): FloatArray

    external fun writePointCloudPly(handle: Long, path: String): Boolean

    /** `[stage, fraction]`. */
    external fun finalizeProgress(handle: Long): FloatArray

    external fun finalizeScan(
        handle: Long,
        outputDirectory: String,
        baseName: String,
        formatsMask: Int,
        targetTriangles: Int,
        atlasSize: Int,
        zipObj: Boolean,
        switchToSplat: Boolean,
    ): Boolean

    external fun nativeVersion(): String
}
