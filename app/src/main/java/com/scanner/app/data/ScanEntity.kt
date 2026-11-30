package com.scanner.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Status of a scan as it moves through the pipeline. */
enum class ScanStatus {
    SCANNING,
    FINALIZING,
    READY,
    FAILED,
}

/** One row per captured environment / object. */
@Entity(
    tableName = "scans",
    indices = [Index("createdAt"), Index("status")],
)
data class ScanEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(name = "status") val status: ScanStatus,
    /** Root folder of the raw session (depth dumps, keyframes). */
    val sessionDir: String,
    /** Root folder of finalised assets. */
    val exportDir: String,
    /** Preferred preview artifact (absolute path) for the gallery. */
    val thumbnailPath: String? = null,
    /** Main model file (.glb) for the viewer. */
    val modelPath: String? = null,
    val pointCloudPath: String? = null,
    val texturePath: String? = null,
    val triangleCount: Int = 0,
    val vertexCount: Int = 0,
    val keyframeCount: Int = 0,
    val durationSeconds: Float = 0f,
    val coveragePercent: Float = 0f,
    val volumeM3: Float = 0f,
    /** Serialised bounding box: minX,minY,minZ,maxX,maxY,maxZ. */
    val bounds: String? = null,
    /** Format mask used for the export (see ExportFormat). */
    val formats: Int = 0,
    val sizeBytes: Long = 0,
    val favorite: Boolean = false,
    val notes: String = "",
) {
    val boundsArray: FloatArray
        get() = bounds?.split(',')?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()
            ?: FloatArray(0)
}

/** Artifact produced by an export, shown in the share / export sheet. */
@Entity(
    tableName = "artifacts",
    indices = [Index("scanId")],
)
data class ArtifactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scanId: String,
    val path: String,
    val format: String,
    val bytes: Long,
    val createdAt: Long,
)
