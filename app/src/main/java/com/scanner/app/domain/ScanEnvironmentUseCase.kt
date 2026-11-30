package com.scanner.app.domain

import com.scanner.app.data.ScanEntity
import com.scanner.app.data.ScanRepository
import com.scanner.app.data.ScanStatus
import com.scanner.app.data.SettingsDataStore
import com.scanner.app.nativebridge.NativeScanner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Drives one native scanning session: owns the JNI handle, converts ARCore
 * frames into native calls and turns packed JNI buffers back into geometry for
 * the renderer.
 *
 * Threading contract: every method must be called on [dispatcher] (series), so
 * native state is never touched concurrently. The ViewModel uses
 * `Dispatchers.Default` + `limitedParallelism(1)`.
 */
class ScanEnvironmentUseCase(
    private val repository: ScanRepository,
    private val settings: SettingsDataStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    private var handle: Long = 0L
    private var scanId: String? = null
    private val _hud = MutableStateFlow(HudState())
    val hud: StateFlow<HudState> = _hud.asStateFlow()

    val isActive: Boolean get() = handle != 0L

    suspend fun begin(quality: SettingsDataStore.QualityPreset): ScanEntity =
        withContext(dispatcher) {
            check(handle == 0L) { "session already active" }
            val scan = repository.createScan()
            scanId = scan.id
            // Grid is 2.5x larger than the voxel count to cover a ~5 m room at
            // the chosen resolution while bounding native memory (~40 MB).
            val gridDim = minOf(quality.gridDim * 2, 256)
            handle = NativeScanner.createSession(
                sessionDirectory = scan.sessionDir,
                voxelSize = quality.voxelSize,
                gridDim = gridDim,
                originX = -0.5f * quality.voxelSize * gridDim,
                originY = -0.5f * quality.voxelSize * gridDim,
                originZ = -0.5f * quality.voxelSize * gridDim,
            )
            require(handle != 0L) { "native session allocation failed" }
            scan
        }

    suspend fun start(pose: FloatArray, timestampSeconds: Double) = withContext(dispatcher) {
        if (handle != 0L) NativeScanner.startSession(handle, pose, timestampSeconds)
    }

    suspend fun pushDepth(
        depthMetres: FloatArray,
        width: Int,
        height: Int,
        intrinsics: FloatArray,
        pose: FloatArray,
        timestampSeconds: Double,
        rgba: ByteArray?,
        colorWidth: Int,
        colorHeight: Int,
    ): Boolean = withContext(dispatcher) {
        if (handle == 0L) return@withContext false
        val ok = NativeScanner.addDepthFrame(
            handle = handle,
            depth = depthMetres,
            width = width,
            height = height,
            fx = intrinsics[0],
            fy = intrinsics[1],
            cx = intrinsics[2],
            cy = intrinsics[3],
            pose = pose,
            timestampSeconds = timestampSeconds,
            rgba = rgba,
            colorWidth = colorWidth,
            colorHeight = colorHeight,
        )
        if (ok) _hud.value = HudState.fromNative(NativeScanner.hud(handle))
        ok
    }

    suspend fun pushKeyframe(
        rgba: ByteArray,
        width: Int,
        height: Int,
        intrinsics: FloatArray,
        pose: FloatArray,
        timestampSeconds: Double,
    ): Boolean = withContext(dispatcher) {
        if (handle == 0L) return@withContext false
        NativeScanner.addKeyframe(
            handle, rgba, width, height,
            intrinsics[0], intrinsics[1], intrinsics[2], intrinsics[3],
            pose, timestampSeconds,
        )
    }

    suspend fun pushImu(
        timestampSeconds: Double,
        gyro: FloatArray,
        accel: FloatArray,
    ) = withContext(dispatcher) {
        if (handle == 0L) return@withContext
        NativeScanner.addImu(handle, timestampSeconds, gyro[0], gyro[1], gyro[2], accel[0], accel[1], accel[2])
    }

    /** Extracts the live preview mesh for the AR overlay. */
    suspend fun previewMesh(voxelStride: Float = 1f): MeshGeometry = withContext(dispatcher) {
        if (handle == 0L) return@withContext MeshGeometry.EMPTY
        MeshGeometry.unpack(NativeScanner.previewMesh(handle, voxelStride))
    }

    suspend fun radarCloud(maxPoints: Int = 40_000): RadarCloud = withContext(dispatcher) {
        if (handle == 0L) return@withContext RadarCloud.EMPTY
        RadarCloud.unpack(NativeScanner.radarCloud(handle, maxPoints))
    }

    suspend fun stop(): HudState = withContext(dispatcher) {
        val snapshot = _hud.value
        if (handle != 0L) {
            NativeScanner.stopSession(handle)
            _hud.value = HudState.fromNative(NativeScanner.hud(handle))
        }
        _hud.value
    }

    /**
     * Finalises the scan (mesh cleanup, UV unwrap, texture bake, export) and
     * updates the database row. Returns the refreshed entity.
     */
    suspend fun finalizeAndExport(
        targetTriangles: Int = 300_000,
        atlasSize: Int = 2048,
        formatsMask: Int = 0x1,
    ): ScanEntity? = withContext(dispatcher) {
        val id = scanId ?: return@withContext null
        if (handle == 0L) return@withContext repository.scan(id)
        val scan = repository.scan(id) ?: return@withContext null
        repository.update(scan.copy(status = ScanStatus.FINALIZING))

        val base = "model"
        val success = NativeScanner.finalizeScan(
            handle = handle,
            outputDirectory = scan.exportDir,
            baseName = base,
            formatsMask = formatsMask,
            targetTriangles = targetTriangles,
            atlasSize = atlasSize,
            zipObj = true,
            switchToSplat = (formatsMask and 0x20) != 0,
        )

        val exportDir = File(scan.exportDir)
        val files = exportDir.listFiles()?.toList().orEmpty()
        repository.recordArtifacts(id, files)

        val glb = File(exportDir, "$base.glb").takeIf { it.exists() }
        val texture = File(exportDir, "${base}_albedo.png").takeIf { it.exists() }
        val ply = File(exportDir, "$base.ply").takeIf { it.exists() }
        val updated = scan.copy(
            status = if (success) ScanStatus.READY else ScanStatus.FAILED,
            modelPath = glb?.absolutePath,
            pointCloudPath = ply?.absolutePath,
            texturePath = texture?.absolutePath,
            keyframeCount = _hud.value.keyframeCount,
            durationSeconds = _hud.value.elapsedSeconds,
            coveragePercent = _hud.value.coveragePercent,
            volumeM3 = _hud.value.volumeM3,
            bounds = _hud.value.min.joinToString(",") + "," +
                _hud.value.max.joinToString(","),
            formats = formatsMask,
            sizeBytes = files.sumOf { it.length() },
        )
        repository.update(updated)
        NativeScanner.destroySession(handle)
        handle = 0L
        repository.scan(id)
    }

    /** Releases native resources without finalising (user aborted). */
    suspend fun cancelAndRelease() = withContext(dispatcher) {
        if (handle != 0L) {
            NativeScanner.stopSession(handle)
            NativeScanner.destroySession(handle)
            handle = 0L
        }
        _hud.value = HudState()
    }

    suspend fun exportPointCloudQuick(path: String): Boolean = withContext(dispatcher) {
        handle != 0L && NativeScanner.writePointCloudPly(handle, path)
    }

    /**
     * Reads the native finalisation stage.
     *
     * Deliberately **not** dispatched onto [dispatcher]: that dispatcher is
     * `limitedParallelism(1)`, and `finalizeAndExport()` occupies its only slot
     * for the whole finalisation. Polling through it would never get a turn and
     * the progress bar would sit at 0% until the work was already done.
     *
     * Reading is safe outside the dispatcher because the stage/fraction pair is
     * two `std::atomic` fields in the native session (see `finalizeProgress` in
     * jni_bridge.cpp) — the JNI handle itself is only dereferenced, never
     * mutated.
     */
    fun finalizeProgress(): Pair<Int, Float> {
        if (handle == 0L) return 0 to 0f
        val values = NativeScanner.finalizeProgress(handle)
        if (values.size < 2) return 0 to 0f
        return values[0].toInt() to values[1]
    }

    fun currentScanId(): String? = scanId
}
