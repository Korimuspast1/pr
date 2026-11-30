package com.scanner.app.ui.viewer

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scanner.app.data.ArtifactEntity
import com.scanner.app.data.ModelRepository
import com.scanner.app.data.ScanEntity
import com.scanner.app.data.ScanRepository
import com.scanner.app.domain.ExportModelUseCase
import com.scanner.app.domain.MeasureModelUseCase
import com.scanner.app.domain.Measurement
import com.scanner.app.domain.MeshGeometry
import com.scanner.app.domain.ViewerMode
import com.scanner.app.renderer.GlbLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Loads a finished scan for the viewer, owns measurement state (Module C). */
class ViewerViewModel(application: Application) : AndroidViewModel(application) {

    data class UiState(
        val loading: Boolean = true,
        val scan: ScanEntity? = null,
        val mesh: MeshGeometry = MeshGeometry.EMPTY,
        val texture: Bitmap? = null,
        val name: String = "",
        val error: String? = null,
        val mode: ViewerMode = ViewerMode.TEXTURED,
        val measuring: Boolean = false,
        val pendingPoint: FloatArray? = null,
        val measurements: List<Measurement> = emptyList(),
        val artifacts: List<ArtifactEntity> = emptyList(),
        val joystickMode: Boolean = false,
    ) {
        val latestMeasurement: Measurement? get() = measurements.lastOrNull()
    }

    private val scans = ScanRepository(application)
    private val models = ModelRepository(application)
    private val exporter = ExportModelUseCase(application, scans)
    private val measureUseCase = MeasureModelUseCase()

    data class Bounds(
        val min: FloatArray,
        val max: FloatArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Bounds) return false
            return min.contentEquals(other.min) && max.contentEquals(other.max)
        }

        override fun hashCode(): Int = 31 * min.contentHashCode() + max.contentHashCode()

        val size: FloatArray
            get() = floatArrayOf(max[0] - min[0], max[1] - min[1], max[2] - min[2])
    }

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var loadedScanId: String? = null
    private var uvs: FloatArray? = null

    fun load(scanId: String) {
        if (loadedScanId == scanId && _ui.value.mesh.vertexCount > 0) return
        loadedScanId = scanId
        viewModelScope.launch {
            _ui.value = _ui.value.copy(loading = true, error = null)
            val scan = scans.scan(scanId)
            if (scan == null) {
                _ui.value = _ui.value.copy(loading = false, error = "Scan not found")
                return@launch
            }
            val handle = models.resolve(scan)
            val artifacts = exporter.artifacts(scanId).map { it.artifact }
            val glb = handle.glb
            val result = withContext(Dispatchers.IO) {
                if (glb != null) GlbLoader.load(glb) else null
            }
            if (result == null) {
                _ui.value = _ui.value.copy(
                    loading = false,
                    scan = scan,
                    artifacts = artifacts,
                    error = "No model file found. Re-export the scan to view it in 3D.",
                )
                return@launch
            }
            measureUseCase.setGeometry(result.mesh)
            uvs = result.textureCoordinates
            _ui.value = _ui.value.copy(
                loading = false,
                scan = scan,
                mesh = result.mesh,
                texture = result.texture,
                name = scan.name,
                artifacts = artifacts,
            )
        }
    }

    fun textureCoordinates(): FloatArray? = uvs

    fun setMode(mode: ViewerMode) {
        _ui.value = _ui.value.copy(mode = mode)
    }

    fun toggleJoystick() {
        _ui.value = _ui.value.copy(joystickMode = !_ui.value.joystickMode)
    }

    fun setMeasuring(enabled: Boolean) {
        _ui.value = _ui.value.copy(measuring = enabled, pendingPoint = null)
    }

    /** Tap-to-measure: two consecutive picks form a measurement. */
    fun onPick(origin: FloatArray, direction: FloatArray) {
        if (!_ui.value.measuring) return
        val hit = measureUseCase.pick(origin, direction) ?: return
        val pending = _ui.value.pendingPoint
        if (pending == null) {
            _ui.value = _ui.value.copy(pendingPoint = hit)
        } else {
            val measurement = Measurement(start = pending, end = hit)
            _ui.value = _ui.value.copy(
                pendingPoint = null,
                measurements = _ui.value.measurements + measurement,
            )
        }
    }

    fun clearMeasurements() {
        _ui.value = _ui.value.copy(measurements = emptyList(), pendingPoint = null)
    }

    fun deleteLastMeasurement() {
        val list = _ui.value.measurements
        if (list.isNotEmpty()) {
            _ui.value = _ui.value.copy(measurements = list.dropLast(1))
        }
    }

    fun share(file: File) {
        viewModelScope.launch {
            val artifact = _ui.value.artifacts.firstOrNull { it.path == file.absolutePath } ?: return@launch
            val intent = exporter.shareIntent(artifact).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            getApplication<Application>().startActivity(intent)
        }
    }

    fun shareAll() {
        viewModelScope.launch {
            val artifacts = _ui.value.artifacts
            if (artifacts.isEmpty()) return@launch
            val intent = if (artifacts.size == 1) {
                exporter.shareIntent(artifacts.first())
            } else {
                exporter.shareAllIntent(artifacts)
            } ?: return@launch
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            getApplication<Application>().startActivity(intent)
        }
    }

    fun bounds(): Bounds? {
        val mesh = _ui.value.mesh
        if (mesh.vertexCount == 0) return null
        val min = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        val max = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in 0 until mesh.vertexCount) {
            for (axis in 0..2) {
                val v = mesh.positions[i * 3 + axis]
                if (v < min[axis]) min[axis] = v
                if (v > max[axis]) max[axis] = v
            }
        }
        return Bounds(min, max)
    }

    /** Signed mesh volume via the divergence theorem (m³). */
    fun volume(): Float {
        val mesh = _ui.value.mesh
        if (mesh.triangleCount == 0) return 0f
        var sixVolume = 0.0
        var i = 0
        while (i + 2 < mesh.indices.size) {
            val a = mesh.indices[i] * 3
            val b = mesh.indices[i + 1] * 3
            val c = mesh.indices[i + 2] * 3
            val ax = mesh.positions[a]; val ay = mesh.positions[a + 1]; val az = mesh.positions[a + 2]
            val bx = mesh.positions[b]; val by = mesh.positions[b + 1]; val bz = mesh.positions[b + 2]
            val cx = mesh.positions[c]; val cy = mesh.positions[c + 1]; val cz = mesh.positions[c + 2]
            sixVolume += (ax * (by * cz - bz * cy) - ay * (bx * cz - bz * cx) + az * (bx * cy - by * cx)).toDouble()
            i += 3
        }
        return kotlin.math.abs(sixVolume / 6.0).toFloat()
    }
}
