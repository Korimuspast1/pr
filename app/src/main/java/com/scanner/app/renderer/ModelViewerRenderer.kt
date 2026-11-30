package com.scanner.app.renderer

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import com.scanner.app.domain.MeshGeometry
import com.scanner.app.domain.RadarCloud
import com.scanner.app.domain.ViewerMode
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

/**
 * Orbit / first-person viewer for finished models (Module C).
 *
 * Lighting: key directional light + hemisphere ambient inside `mesh_frag.glsl`,
 * plus a ground grid. View modes: Textured / Wireframe / Points / X-Ray. The
 * point mode re-uses the radar sprite renderer with the mesh vertex colours.
 *
 * Interaction is a pure orbit camera (yaw/pitch/distance/target); the joystick
 * "first person" mode is achieved by flying the orbit target with WASD-style
 * input from the UI layer (see `ViewerScreen`).
 */
class ModelViewerRenderer(
    private val context: Context,
    private val onModelReady: (vertexCount: Int, triangleCount: Int) -> Unit,
) : GLSurfaceView.Renderer {

    @Volatile var mode: ViewerMode = ViewerMode.TEXTURED
    @Volatile var autoRotate: Boolean = false
    @Volatile var yaw: Float = 0.6f
    @Volatile var pitch: Float = 0.35f
    @Volatile var distance: Float = 3f
    @Volatile var target: FloatArray = floatArrayOf(0f, 0f, 0f)

    /** Camera position (world space, column-major view matrix translation). */
    fun cameraPosition(): FloatArray = floatArrayOf(viewMatrix[12], viewMatrix[13], viewMatrix[14])

    /** Last built view-projection matrix, copy for off-thread ray maths. */
    fun lastViewProjection(): FloatArray = viewProjection.copyOf()

    /** World-space ray for a screen tap using the last rendered frame. */
    fun rayAt(screenX: Float, screenY: Float, width: Int, height: Int): Pair<FloatArray, FloatArray> =
        screenRay(screenX, screenY, width, height)

    private var meshRenderer: MeshRenderer? = null
    private var pointRenderer: RadarRenderer? = null
    private var gridRenderer: GridRenderer? = null
    private var overlayRenderer: LineRenderer? = null

    /** Measurement overlay (world-space line segments). */
    @Volatile var overlayLines: FloatArray = FloatArray(0)
    private var currentMesh: MeshGeometry = MeshGeometry.EMPTY
    private var uvs: FloatArray? = null
    private var albedo: Bitmap? = null
    private var pointCloud: RadarCloud = RadarCloud.EMPTY
    private var modelCenter = floatArrayOf(0f, 0f, 0f)
    private var modelRadius = 1f
    private var meshBounds = floatArrayOf(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f)
    private val viewMatrix = FloatArray(16)
    private val projectionMatrix = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private var lastFrameNanos = 0L

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.055f, 0.06f, 0.07f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        meshRenderer = MeshRenderer(context, ShaderAssets.meshVertex, ShaderAssets.meshFragment)
        pointRenderer = RadarRenderer(context, ShaderAssets.radarVertex, ShaderAssets.radarFragment)
        gridRenderer = GridRenderer(context)
        overlayRenderer = LineRenderer(context)
        lastFrameNanos = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        val aspect = width.toFloat() / height.coerceAtLeast(1)
        matrixPerspective(projectionMatrix, 45f, aspect, 0.01f, 200f)
        gridRenderer?.viewportAspect = aspect
    }

    fun setModel(mesh: MeshGeometry, uvs: FloatArray? = null, albedo: Bitmap? = null) {
        currentMesh = mesh
        this.uvs = uvs
        this.albedo = albedo
        pointCloud = buildCloud(mesh)
        if (mesh.vertexCount > 0) {
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var maxZ = -Float.MAX_VALUE
            for (i in 0 until mesh.vertexCount) {
                val x = mesh.positions[i * 3]
                val y = mesh.positions[i * 3 + 1]
                val z = mesh.positions[i * 3 + 2]
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (z < minZ) minZ = z
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                if (z > maxZ) maxZ = z
            }
            modelCenter = floatArrayOf(
                (minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f,
            )
            target = modelCenter.copyOf()
            modelRadius = kotlin.math.sqrt(
                (maxX - minX) * (maxX - minX) + (maxY - minY) * (maxY - minY) +
                    (maxZ - minZ) * (maxZ - minZ),
            ) * 0.5f
            meshBounds = floatArrayOf(minX, minY, minZ, maxX, maxY, maxZ)
            distance = modelRadius * 2.4f
        }
        onModelReady(mesh.vertexCount, mesh.triangleCount)
    }

    /** Points-only model (PLY / splat fallback). */
    fun setPointCloud(cloud: RadarCloud) {
        pointCloud = cloud
        currentMesh = MeshGeometry.EMPTY
        if (cloud.count > 0) {
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var maxZ = -Float.MAX_VALUE
            for (i in 0 until cloud.count) {
                val x = cloud.positions[i * 3]
                val y = cloud.positions[i * 3 + 1]
                val z = cloud.positions[i * 3 + 2]
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (z < minZ) minZ = z
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                if (z > maxZ) maxZ = z
            }
            modelCenter = floatArrayOf(
                (minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f,
            )
            target = modelCenter.copyOf()
            modelRadius = kotlin.math.sqrt(
                (maxX - minX) * (maxX - minX) + (maxY - minY) * (maxY - minY) +
                    (maxZ - minZ) * (maxZ - minZ),
            ) * 0.5f
            meshBounds = floatArrayOf(minX, minY, minZ, maxX, maxY, maxZ)
            distance = modelRadius * 2.4f
        }
        onModelReady(0, 0)
    }

    fun modelBounds(): FloatArray = meshBounds.copyOf()

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val now = System.nanoTime()
        val dt = (now - lastFrameNanos) / 1e9f
        lastFrameNanos = now
        if (autoRotate) yaw += dt * 0.35f

        pitch = pitch.coerceIn(-1.5f, 1.5f)
        distance = distance.coerceIn(0.02f, 500f)

        val eye = floatArrayOf(
            target[0] + distance * cos(pitch) * sin(yaw),
            target[1] + distance * sin(pitch),
            target[2] + distance * cos(pitch) * cos(yaw),
        )
        matrixLookAt(viewMatrix, eye, target, floatArrayOf(0f, 1f, 0f))
        multiply(viewProjection, projectionMatrix, viewMatrix)

        gridRenderer?.draw(viewProjection, target, modelRadius)

        val renderer = meshRenderer
        if (currentMesh.vertexCount > 0 && renderer != null) {
            val color = when (mode) {
                ViewerMode.XRAY -> floatArrayOf(0.2f, 0.9f, 1f, 0.30f)
                ViewerMode.WIREFRAME -> floatArrayOf(0.55f, 0.95f, 1f, 0.9f)
                else -> floatArrayOf(1f, 1f, 1f, 1f)
            }
            if (mode == ViewerMode.XRAY) {
                GLES30.glDisable(GLES30.GL_CULL_FACE)
            }
            renderer.uploadIfNeeded(currentMesh, uvs)
            if (mode == ViewerMode.TEXTURED) renderer.setTexture(albedo)
            renderer.draw(
                viewProjection = viewProjection,
                model = identity(),
                color = color,
                wireframe = mode == ViewerMode.WIREFRAME,
                timeSeconds = now / 1e9f,
            )
            if (mode == ViewerMode.XRAY) GLES30.glEnable(GLES30.GL_CULL_FACE)
        }

        val overlay = overlayLines
        if (overlay.isNotEmpty()) {
            overlayRenderer?.draw(viewProjection, overlay, floatArrayOf(1f, 0.82f, 0.25f, 1f))
        }

        if ((mode == ViewerMode.POINT_CLOUD || currentMesh.vertexCount == 0) && pointCloud.count > 0) {
            pointRenderer?.uploadIfNeeded(pointCloud)
            pointRenderer?.draw(
                viewProjection = viewProjection,
                cameraPosition = floatArrayOf(viewMatrix[12], viewMatrix[13], viewMatrix[14]),
                pointSizeDp = 3f,
                timeSeconds = now / 1e9f,
            )
        }
    }

    private fun buildCloud(mesh: MeshGeometry): RadarCloud {
        if (mesh.vertexCount == 0) return RadarCloud.EMPTY
        val stride = if (mesh.vertexCount > 400_000) 3 else 1
        val count = mesh.vertexCount / stride
        val positions = FloatArray(count * 3)
        val colors = FloatArray(count * 3)
        var w = 0
        var i = 0
        while (i < mesh.vertexCount && w < count) {
            positions[w * 3] = mesh.positions[i * 3]
            positions[w * 3 + 1] = mesh.positions[i * 3 + 1]
            positions[w * 3 + 2] = mesh.positions[i * 3 + 2]
            colors[w * 3] = mesh.colors[i * 3]
            colors[w * 3 + 1] = mesh.colors[i * 3 + 1]
            colors[w * 3 + 2] = mesh.colors[i * 3 + 2]
            w++
            i += stride
        }
        return RadarCloud(positions, colors)
    }

    // ---- matrix helpers ---------------------------------------------------

    private fun identity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun multiply(out: FloatArray, a: FloatArray, b: FloatArray) {
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) sum += a[k * 4 + row] * b[col * 4 + k]
                out[col * 4 + row] = sum
            }
        }
    }

    private fun matrixLookAt(out: FloatArray, eye: FloatArray, center: FloatArray, up: FloatArray) {
        val fx = center[0] - eye[0]
        val fy = center[1] - eye[1]
        val fz = center[2] - eye[2]
        val flen = kotlin.math.sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-6f)
        val f = floatArrayOf(fx / flen, fy / flen, fz / flen)
        val s = floatArrayOf(
            f[1] * up[2] - f[2] * up[1],
            f[2] * up[0] - f[0] * up[2],
            f[0] * up[1] - f[1] * up[0],
        )
        val slen = kotlin.math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]).coerceAtLeast(1e-6f)
        s[0] /= slen; s[1] /= slen; s[2] /= slen
        val u = floatArrayOf(
            s[1] * f[2] - s[2] * f[1],
            s[2] * f[0] - s[0] * f[2],
            s[0] * f[1] - s[1] * f[0],
        )
        out[0] = s[0]; out[4] = s[1]; out[8] = s[2]; out[12] = -(s[0] * eye[0] + s[1] * eye[1] + s[2] * eye[2])
        out[1] = u[0]; out[5] = u[1]; out[9] = u[2]; out[13] = -(u[0] * eye[0] + u[1] * eye[1] + u[2] * eye[2])
        out[2] = -f[0]; out[6] = -f[1]; out[10] = -f[2]; out[14] = f[0] * eye[0] + f[1] * eye[1] + f[2] * eye[2]
        out[3] = 0f; out[7] = 0f; out[11] = 0f; out[15] = 1f
    }

    private fun matrixPerspective(out: FloatArray, fovDegrees: Float, aspect: Float, near: Float, far: Float) {
        val f = 1f / kotlin.math.tan(Math.toRadians(fovDegrees.toDouble() / 2.0)).toFloat()
        for (i in out.indices) out[i] = 0f
        out[0] = f / aspect
        out[5] = f
        out[10] = (far + near) / (near - far)
        out[11] = -1f
        out[14] = 2f * far * near / (near - far)
    }

    /** Screen-space ray for tap-to-measure. */
    fun screenRay(screenX: Float, screenY: Float, width: Int, height: Int): Pair<FloatArray, FloatArray> {
        val ndcX = screenX / width * 2f - 1f
        val ndcY = 1f - screenY / height * 2f
        val inv = invert(viewProjection) ?: return Pair(floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, -1f))
        val nearPoint = transform(inv, floatArrayOf(ndcX, ndcY, -1f))
        val farPoint = transform(inv, floatArrayOf(ndcX, ndcY, 1f))
        val dir = floatArrayOf(farPoint[0] - nearPoint[0], farPoint[1] - nearPoint[1], farPoint[2] - nearPoint[2])
        val len = kotlin.math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]).coerceAtLeast(1e-6f)
        dir[0] /= len; dir[1] /= len; dir[2] /= len
        return Pair(nearPoint, dir)
    }

    private fun transform(m: FloatArray, v: FloatArray): FloatArray {
        val x = v[0]; val y = v[1]; val z = v[2]
        val w = m[3] * x + m[7] * y + m[11] * z + m[15]
        val iw = if (kotlin.math.abs(w) < 1e-9f) 1f else 1f / w
        return floatArrayOf(
            (m[0] * x + m[4] * y + m[8] * z + m[12]) * iw,
            (m[1] * x + m[5] * y + m[9] * z + m[13]) * iw,
            (m[2] * x + m[6] * y + m[10] * z + m[14]) * iw,
        )
    }

    private fun invert(m: FloatArray): FloatArray? {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] +
            m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] -
            m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] +
            m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] -
            m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] -
            m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] +
            m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] -
            m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] +
            m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] +
            m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] -
            m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] +
            m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] -
            m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] -
            m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] +
            m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] -
            m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] +
            m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]
        var det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (kotlin.math.abs(det) < 1e-12f) return null
        det = 1f / det
        for (i in 0 until 16) inv[i] *= det
        return inv
    }

    /** Releases GL resources; call from the GL thread when leaving the screen. */
    fun release() {
        meshRenderer?.release()
        pointRenderer?.release()
        gridRenderer?.release()
        overlayRenderer?.release()
    }
}

/** Ground grid + shadow plane for the viewer. */
class GridRenderer(context: Context) {
    var viewportAspect: Float = 1f
    private val program = ShaderProgram.create(context, ShaderAssets.lineVertex, ShaderAssets.lineFragment)
    private val vao = IntArray(1)
    private val vbo = IntArray(1)
    private val vertices: FloatArray = buildGrid()
    private val buffer = java.nio.ByteBuffer.allocateDirect(vertices.size * 4)
        .order(java.nio.ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(vertices)
        .also { it.position(0) }

    init {
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glGenBuffers(1, vbo, 0)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, buffer, GLES30.GL_STATIC_DRAW)
        val pos = program.attribute("aPosition")
        GLES30.glEnableVertexAttribArray(pos)
        GLES30.glVertexAttribPointer(pos, 3, GLES30.GL_FLOAT, false, 12, 0)
        GLES30.glBindVertexArray(0)
    }

    fun draw(viewProjection: FloatArray, center: FloatArray, radius: Float) {
        val size = kotlin.math.max(2f, radius * 3f)
        val model = floatArrayOf(
            size, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, size, 0f,
            center[0], center[1] - radius * 0.7f, center[2], 1f,
        )
        program.use()
        GLES30.glUniformMatrix4fv(program.uniform("uViewProjection"), 1, false, viewProjection, 0)
        GLES30.glUniformMatrix4fv(program.uniform("uModel"), 1, false, model, 0)
        GLES30.glUniform4f(program.uniform("uColor"), 0.25f, 0.32f, 0.38f, 0.55f)
        GLES30.glUniform1i(program.uniform("uMode"), 1)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, vertices.size / 3)
        GLES30.glBindVertexArray(0)
    }

    private fun buildGrid(): FloatArray {
        val lines = ArrayList<Float>()
        val half = 0.5f
        val steps = 20
        for (i in 0..steps) {
            val t = -half + i.toFloat() / steps
            lines.addAll(listOf(t, 0f, -half, t, 0f, half))
            lines.addAll(listOf(-half, 0f, t, half, 0f, t))
        }
        return lines.toFloatArray()
    }

    fun release() {
        GLES30.glDeleteBuffers(1, vbo, 0)
        GLES30.glDeleteVertexArrays(1, vao, 0)
        program.release()
    }
}
