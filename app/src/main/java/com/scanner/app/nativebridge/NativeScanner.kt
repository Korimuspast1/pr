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
     * @param depth metres, width*height, 0 = invalid
     * @param rgba optional RGBA8 at colorWidth x colorHeight for voxel colouring
     */
    external fun addDepthFrame(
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
