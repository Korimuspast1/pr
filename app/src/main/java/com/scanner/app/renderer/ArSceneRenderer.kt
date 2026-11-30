package com.scanner.app.renderer

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.SystemClock
import com.google.ar.core.Session
import com.scanner.app.domain.MeshGeometry
import com.scanner.app.domain.RadarCloud
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

/**
 * OpenGL ES 3.0 renderer for the scanning viewport.
 *
 * Layers (bottom to top):
 *   1. ARCore camera background (external OES texture, supplied by ARCore).
 *   2. Live preview mesh (vertex-coloured, drawn with a simple Lambert shader).
 *   3. Radar point sprite overlay (`radar.vert` / `radar.frag`), depth-tested
 *      against the camera depth texture so points only show where they were
 *      measured.
 *   4. HUD scan-volume box.
 *
 * The renderer is deliberately framework-free (no Filament dependency) so the
 * app stays lean; the mesh viewer screen re-uses the same shader set.
 */
class ArSceneRenderer(
    private val context: Context,
    private val sessionProvider: () -> Session?,
) : GLSurfaceView.Renderer {

    @Volatile private var previewMesh: MeshGeometry = MeshGeometry.EMPTY
    @Volatile private var radar: RadarCloud = RadarCloud.EMPTY
    @Volatile private var scanVolume: FloatArray = FloatArray(6)
    @Volatile var showRadar: Boolean = true
    @Volatile var showWireframe: Boolean = false

    /**
     * Invoked on the GL thread at the end of every rendered frame, after
     * `session.update()`. The host uses it to feed depth into the TSDF without
     * touching the ARCore session from another thread.
     */
    @Volatile var frameListener: ((com.google.ar.core.Frame) -> Unit)? = null

    private lateinit var cameraBackground: CameraBackgroundRenderer
    private lateinit var meshRenderer: MeshRenderer
    private lateinit var radarRenderer: RadarRenderer
    private lateinit var boxRenderer: LineBoxRenderer

    private val viewMatrix = FloatArray(16)
    private val projectionMatrix = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private val modelMatrix = FloatArray(16)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.02f, 0.02f, 0.025f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        // The camera image is seen from *behind* the camera, so ARCore's
        // default CCW winding appears clockwise on screen.
        GLES30.glFrontFace(GLES30.GL_CW)
        cameraBackground = CameraBackgroundRenderer(context)
        meshRenderer = MeshRenderer(context, ShaderAssets.meshVertex, ShaderAssets.meshFragment)
        radarRenderer = RadarRenderer(context, ShaderAssets.radarVertex, ShaderAssets.radarFragment)
        boxRenderer = LineBoxRenderer(context)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        boxRenderer.viewportWidth = width.toFloat()
        boxRenderer.viewportHeight = height.toFloat()
        cameraBackground.onViewportChanged(width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val session = sessionProvider()
        if (session == null) {
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            return
        }
        session.setCameraTextureName(cameraBackground.textureId)
        val frame = try {
            session.update()
        } catch (e: Exception) {
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            return
        }
        val camera = frame.camera
        if (camera.trackingState == com.google.ar.core.TrackingState.TRACKING) {
            camera.getViewMatrix(viewMatrix, 0)
            camera.getProjectionMatrix(projectionMatrix, 0, 0.05f, 20f)
        }
        cameraBackground.update(frame)
        cameraBackground.draw()

        multiply(viewProjection, projectionMatrix, viewMatrix)
        identity(modelMatrix)

        if (previewMesh.triangleCount > 0) {
            meshRenderer.uploadIfNeeded(previewMesh)
            meshRenderer.draw(
                viewProjection = viewProjection,
                model = modelMatrix,
                color = floatArrayOf(0.28f, 0.92f, 1f, 0.32f),
                wireframe = showWireframe,
                timeSeconds = SystemClock.elapsedRealtimeNanos() / 1e9f,
            )
        }

        if (showRadar && radar.count > 0) {
            radarRenderer.uploadIfNeeded(radar)
            radarRenderer.draw(
                viewProjection = viewProjection,
                cameraPosition = floatArrayOf(viewMatrix[12], viewMatrix[13], viewMatrix[14]),
                pointSizeDp = 4.5f,
                timeSeconds = SystemClock.elapsedRealtimeNanos() / 1e9f,
            )
        }

        if (scanVolume[3] > scanVolume[0]) {
            boxRenderer.draw(viewProjection, scanVolume)
        }

        frameListener?.invoke(frame)
    }

    fun setPreviewMesh(mesh: MeshGeometry) {
        previewMesh = mesh
    }

    /** Releases GL resources; call from the GL thread when leaving the screen. */
    fun release() {
        if (::cameraBackground.isInitialized) cameraBackground.release()
        if (::meshRenderer.isInitialized) meshRenderer.release()
        if (::radarRenderer.isInitialized) radarRenderer.release()
        if (::boxRenderer.isInitialized) boxRenderer.release()
    }

    fun setRadar(cloud: RadarCloud) {
        radar = cloud
    }

    fun setScanVolume(min: FloatArray, max: FloatArray) {
        scanVolume = floatArrayOf(min[0], min[1], min[2], max[0], max[1], max[2])
    }

    private fun identity(matrix: FloatArray) {
        for (i in 0 until 16) matrix[i] = if (i % 5 == 0) 1f else 0f
    }

    /** column-major 4x4 multiply: out = a * b */
    private fun multiply(out: FloatArray, a: FloatArray, b: FloatArray) {
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += a[k * 4 + row] * b[col * 4 + k]
                }
                out[col * 4 + row] = sum
            }
        }
    }
}

/** Unit-sphere/cube helpers used by the renderers. */
internal object GeometryPresets {

    /** Unit cube line list: 12 edges * 2 vertices * 3 floats. */
    fun unitCubeLines(): FloatArray {
        val v = floatArrayOf(
            -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, -0.5f,
            0.5f, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f,
            0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f,
            -0.5f, 0.5f, -0.5f, -0.5f, -0.5f, -0.5f,
            -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f,
            0.5f, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f,
            0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f,
            -0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f,
            -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f,
            0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f,
            0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f,
            -0.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0.5f,
        )
        return v
    }

    /** Unit quad for the camera background. */
    fun unitQuad(): FloatArray = floatArrayOf(
        -1f, -1f, 0f, 0f,
        1f, -1f, 1f, 0f,
        -1f, 1f, 0f, 1f,
        1f, 1f, 1f, 1f,
    )
}

/** Small utility: rotate a point around Y (used by shader previews/tests). */
internal fun rotateY(x: Float, z: Float, angle: Float): FloatArray {
    val c = cos(angle)
    val s = sin(angle)
    return floatArrayOf(c * x + s * z, -s * x + c * z)
}
