package com.scanner.app.renderer

import android.content.Context
import android.opengl.GLES30
import com.scanner.app.domain.RadarCloud
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Glowing radar point sprites for the depth overlay (Module A.2).
 *
 * Colour is driven in-shader from distance + confidence:
 *   * red   — too close / unmapped,
 *   * cyan  — locked surface,
 *   * white — high-confidence close-range hit.
 * The fragment shader draws a soft gaussian sprite with additive blending.
 */
class RadarRenderer(context: Context, vertexAsset: String, fragmentAsset: String) {

    private val program = ShaderProgram.create(context, vertexAsset, fragmentAsset)
    private val vao = IntArray(1)
    private val vbo = IntArray(1)
    private var pointCount = 0
    private var revision = -1

    init {
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glGenBuffers(1, vbo, 0)
    }

    fun uploadIfNeeded(cloud: RadarCloud) {
        if (cloud.count == 0) {
            pointCount = 0
            return
        }
        val rev = cloud.positions.hashCode() * 31 + cloud.count
        if (rev == revision) return
        val interleaved = FloatArray(cloud.count * 6)
        for (i in 0 until cloud.count) {
            val s = i * 3
            val d = i * 6
            interleaved[d] = cloud.positions[s]
            interleaved[d + 1] = cloud.positions[s + 1]
            interleaved[d + 2] = cloud.positions[s + 2]
            interleaved[d + 3] = cloud.colors[s]
            interleaved[d + 4] = cloud.colors[s + 1]
            interleaved[d + 5] = cloud.colors[s + 2]
        }
        val buffer: FloatBuffer = ByteBuffer.allocateDirect(interleaved.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(interleaved)
        buffer.position(0)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER, interleaved.size * 4, buffer, GLES30.GL_DYNAMIC_DRAW,
        )
        val positionLoc = program.attribute("aPosition")
        val colorLoc = program.attribute("aColor")
        GLES30.glEnableVertexAttribArray(positionLoc)
        GLES30.glVertexAttribPointer(positionLoc, 3, GLES30.GL_FLOAT, false, 24, 0)
        GLES30.glEnableVertexAttribArray(colorLoc)
        GLES30.glVertexAttribPointer(colorLoc, 3, GLES30.GL_FLOAT, false, 24, 12)
        GLES30.glBindVertexArray(0)
        pointCount = cloud.count
        revision = rev
    }

    fun draw(viewProjection: FloatArray, cameraPosition: FloatArray, pointSizeDp: Float, timeSeconds: Float) {
        if (pointCount == 0) return
        program.use()
        GLES30.glUniformMatrix4fv(program.uniform("uViewProjection"), 1, false, viewProjection, 0)
        GLES30.glUniform3fv(program.uniform("uCamera"), 1, cameraPosition, 0)
        GLES30.glUniform1f(program.uniform("uPointSize"), pointSizeDp)
        GLES30.glUniform1f(program.uniform("uTime"), timeSeconds)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)  // additive glow
        GLES30.glDepthMask(false)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, pointCount)
        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    fun release() {
        GLES30.glDeleteBuffers(1, vbo, 0)
        GLES30.glDeleteVertexArrays(1, vao, 0)
        program.release()
    }
}
