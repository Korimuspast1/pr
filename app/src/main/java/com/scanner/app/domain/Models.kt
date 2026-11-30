package com.scanner.app.domain

/**
 * UI-friendly snapshot of the native HUD (17 floats from NativeScanner.hud()).
 */
data class HudState(
    val coveragePercent: Float = 0f,
    val volumeM3: Float = 0f,
    val frameCount: Int = 0,
    val keyframeCount: Int = 0,
    val pointCount: Int = 0,
    val surfaceVoxels: Int = 0,
    val driftDegrees: Float = 0f,
    val trackingQuality: Float = 1f,
    val elapsedSeconds: Float = 0f,
    val min: FloatArray = FloatArray(3),
    val max: FloatArray = FloatArray(3),
    val hasData: Boolean = false,
    val voxelSize: Float = 0.03f,
) {
    val boundsSize: FloatArray
        get() = floatArrayOf(max[0] - min[0], max[1] - min[1], max[2] - min[2])

    val trackingLabel: String
        get() = when {
            trackingQuality > 0.75f -> "TRACKING"
            trackingQuality > 0.4f -> "MOVE SLOWER"
            else -> "POOR TRACKING"
        }

    companion object {
        fun fromNative(values: FloatArray): HudState {
            if (values.size < 17) return HudState()
            return HudState(
                coveragePercent = values[0],
                volumeM3 = values[1],
                frameCount = values[2].toInt(),
                keyframeCount = values[3].toInt(),
                pointCount = values[4].toInt(),
                surfaceVoxels = values[5].toInt(),
                driftDegrees = values[6],
                trackingQuality = values[7],
                elapsedSeconds = values[8],
                min = floatArrayOf(values[9], values[10], values[11]),
                max = floatArrayOf(values[12], values[13], values[14]),
                hasData = values[15] > 0.5f,
                voxelSize = values[16],
            )
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HudState) return false
        return coveragePercent == other.coveragePercent && frameCount == other.frameCount &&
            surfaceVoxels == other.surfaceVoxels && trackingQuality == other.trackingQuality &&
            volumeM3 == other.volumeM3
    }

    override fun hashCode(): Int {
        var result = coveragePercent.hashCode()
        result = 31 * result + frameCount
        result = 31 * result + surfaceVoxels
        result = 31 * result + trackingQuality.hashCode()
        result = 31 * result + volumeM3.hashCode()
        return result
    }
}

/** Mesh payload decoded from the packed float array returned by JNI. */
data class MeshGeometry(
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: FloatArray,
    val indices: IntArray,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3

    companion object {
        val EMPTY = MeshGeometry(FloatArray(0), FloatArray(0), FloatArray(0), IntArray(0))

        fun unpack(packed: FloatArray?): MeshGeometry {
            if (packed == null || packed.size < 2) return EMPTY
            val vertexCount = packed[0].toInt()
            val indexCount = packed[1].toInt()
            if (vertexCount <= 0 || packed.size < 2 + vertexCount * 9 + indexCount) return EMPTY
            val positions = FloatArray(vertexCount * 3)
            val normals = FloatArray(vertexCount * 3)
            val colors = FloatArray(vertexCount * 3)
            var offset = 2
            for (i in 0 until vertexCount) {
                positions[i * 3] = packed[offset++]
                positions[i * 3 + 1] = packed[offset++]
                positions[i * 3 + 2] = packed[offset++]
                normals[i * 3] = packed[offset++]
                normals[i * 3 + 1] = packed[offset++]
                normals[i * 3 + 2] = packed[offset++]
                colors[i * 3] = packed[offset++]
                colors[i * 3 + 1] = packed[offset++]
                colors[i * 3 + 2] = packed[offset++]
            }
            val indices = IntArray(indexCount) { packed[offset + it].toInt() }
            return MeshGeometry(positions, normals, colors, indices)
        }
    }
}

/** Radar point cloud decoded from the packed float array. */
data class RadarCloud(
    val positions: FloatArray,
    val colors: FloatArray,
) {
    val count: Int get() = positions.size / 3

    companion object {
        val EMPTY = RadarCloud(FloatArray(0), FloatArray(0))

        fun unpack(packed: FloatArray?): RadarCloud {
            if (packed == null || packed.isEmpty()) return EMPTY
            val count = packed[0].toInt()
            if (count <= 0 || packed.size < 1 + count * 6) return EMPTY
            val positions = FloatArray(count * 3)
            val colors = FloatArray(count * 3)
            var offset = 1
            for (i in 0 until count) {
                positions[i * 3] = packed[offset++]
                positions[i * 3 + 1] = packed[offset++]
                positions[i * 3 + 2] = packed[offset++]
                colors[i * 3] = packed[offset++]
                colors[i * 3 + 1] = packed[offset++]
                colors[i * 3 + 2] = packed[offset++]
            }
            return RadarCloud(positions, colors)
        }
    }
}

/** A measurement between two points on the model. */
data class Measurement(
    val start: FloatArray,
    val end: FloatArray,
    val label: String = "",
) {
    val distanceMetres: Float
        get() {
            val dx = end[0] - start[0]
            val dy = end[1] - start[1]
            val dz = end[2] - start[2]
            return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
        }

    fun formatted(): String =
        if (distanceMetres < 1f) {
            "%.1f cm".format(distanceMetres * 100f)
        } else {
            "%.3f m".format(distanceMetres)
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Measurement) return false
        return start.contentEquals(other.start) && end.contentEquals(other.end)
    }

    override fun hashCode(): Int = 31 * start.contentHashCode() + end.contentHashCode()
}

enum class ViewerMode(val label: String) {
    TEXTURED("Textured"),
    WIREFRAME("Wireframe"),
    POINT_CLOUD("Points"),
    XRAY("X-Ray"),
}
