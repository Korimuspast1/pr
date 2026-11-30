package com.scanner.app.renderer

import android.content.Context
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Dynamic world-space line renderer used for measurement overlays, bounding-box
 * diagonals and the model-viewer ground grid fallback.
 *
 * Vertex data is a tightly packed `[x,y,z]*` list drawn with `GL_LINES`.
 */
class LineRenderer(context: Context) {

    private val program =
        ShaderProgram.create(context, ShaderAssets.lineVertex, ShaderAssets.lineFragment)
    private val vao = IntArray(1)
    private val vbo = IntArray(1)

    init {
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glGenBuffers(1, vbo, 0)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        val position = program.attribute("aPosition")
        GLES30.glEnableVertexAttribArray(position)
        GLES30.glVertexAttribPointer(position, 3, GLES30.GL_FLOAT, false, 12, 0)
        GLES30.glBindVertexArray(0)
    }

    fun draw(viewProjection: FloatArray, vertices: FloatArray, color: FloatArray) {
        if (vertices.isEmpty()) return
        val buffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(vertices)
            .also { it.position(0) }
        program.use()
        GLES30.glUniformMatrix4fv(program.uniform("uViewProjection"), 1, false, viewProjection, 0)
        GLES30.glUniformMatrix4fv(program.uniform("uModel"), 1, false, IDENTITY, 0)
        GLES30.glUniform4fv(program.uniform("uColor"), 1, color, 0)
        GLES30.glUniform1i(program.uniform("uMode"), 1)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, buffer, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, vertices.size / 3)
        GLES30.glBindVertexArray(0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    fun release() {
        GLES30.glDeleteBuffers(1, vbo, 0)
        GLES30.glDeleteVertexArrays(1, vao, 0)
        program.release()
    }

    companion object {
        private val IDENTITY = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )

        /**
         * Builds line segments for measurements: the span plus an 8 cm cross at
         * each endpoint so the tap targets stay visible at a distance.
         */
        fun measurementLines(measurements: List<com.scanner.app.domain.Measurement>): FloatArray {
            if (measurements.isEmpty()) return FloatArray(0)
            val out = ArrayList<Float>(measurements.size * 6 * 5)
            for (m in measurements) {
                out.add(m.start[0]); out.add(m.start[1]); out.add(m.start[2])
                out.add(m.end[0]); out.add(m.end[1]); out.add(m.end[2])
                addCross(out, m.start, 0.04f)
                addCross(out, m.end, 0.04f)
            }
            return out.toFloatArray()
        }

        private fun addCross(out: ArrayList<Float>, p: FloatArray, half: Float) {
            out.add(p[0] - half); out.add(p[1]); out.add(p[2])
            out.add(p[0] + half); out.add(p[1]); out.add(p[2])
            out.add(p[0]); out.add(p[1] - half); out.add(p[2])
            out.add(p[0]); out.add(p[1] + half); out.add(p[2])
            out.add(p[0]); out.add(p[1]); out.add(p[2] - half)
            out.add(p[0]); out.add(p[1]); out.add(p[2] + half)
        }
    }
}
