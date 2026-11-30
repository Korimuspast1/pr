package com.scanner.app.renderer

import android.content.Context
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Draws the current scan-volume bounding box (`line.vert` / `line.frag`).
 * The corners fade with height so the box reads as a holographic cage rather
 * than an opaque HUD element.
 */
class LineBoxRenderer(context: Context) {

    var viewportWidth: Float = 1f
    var viewportHeight: Float = 1f

    private val program =
        ShaderProgram.create(context, ShaderAssets.lineVertex, ShaderAssets.lineFragment)
    private val vao = IntArray(1)
    private val vbo = IntArray(1)
    private val vertices: FloatArray = GeometryPresets.unitCubeLines()
    private val buffer: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
        .order(ByteOrder.nativeOrder())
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

    /** [minX,minY,minZ,maxX,maxY,maxZ] in world space. */
    fun draw(viewProjection: FloatArray, bounds: FloatArray) {
        val sx = bounds[3] - bounds[0]
        val sy = bounds[4] - bounds[1]
        val sz = bounds[5] - bounds[2]
        if (sx <= 0f || sy <= 0f || sz <= 0f) return
        val model = floatArrayOf(
            sx, 0f, 0f, 0f,
            0f, sy, 0f, 0f,
            0f, 0f, sz, 0f,
            (bounds[0] + bounds[3]) * 0.5f, (bounds[1] + bounds[4]) * 0.5f,
            (bounds[2] + bounds[5]) * 0.5f, 1f,
        )
        program.use()
        GLES30.glUniformMatrix4fv(program.uniform("uViewProjection"), 1, false, viewProjection, 0)
        GLES30.glUniformMatrix4fv(program.uniform("uModel"), 1, false, model, 0)
        GLES30.glUniform4f(program.uniform("uColor"), 0.25f, 0.95f, 1f, 0.65f)
        GLES30.glUniform1i(program.uniform("uMode"), 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, vertices.size / 3)
        GLES30.glBindVertexArray(0)
    }

    fun release() {
        GLES30.glDeleteBuffers(1, vbo, 0)
        GLES30.glDeleteVertexArrays(1, vao, 0)
        program.release()
    }
}
