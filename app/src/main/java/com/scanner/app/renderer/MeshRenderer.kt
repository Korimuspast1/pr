package com.scanner.app.renderer

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import com.scanner.app.domain.MeshGeometry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer

/**
 * Renders an interleaved position/normal/colour/uv mesh with the scan shader
 * (fresnel rim + scan-line sweep + optional albedo texture + wireframe).
 *
 * Wireframe uses a pre-built unique-edge index buffer because OpenGL ES has no
 * `glPolygonMode`. Textures are uploaded lazily and invalidated by revision so
 * the live overlay (no texture) and the viewer (baked atlas) share one class.
 */
class MeshRenderer(context: Context, vertexAsset: String, fragmentAsset: String) {

    private val program = ShaderProgram.create(context, vertexAsset, fragmentAsset)
    private val vao = IntArray(1)
    private val vbo = IntArray(1)
    private val ibo = IntArray(1)
    private var wireVbo = 0

    private var indexCount = 0
    private var wireIndexCount = 0
    private var uploadedRevision = -1
    private var textureId = 0
    private var textureRevision = -1
    private var useTexture = false

    init {
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glGenBuffers(1, vbo, 0)
        GLES30.glGenBuffers(1, ibo, 0)
        val wireHandle = IntArray(1)
        GLES30.glGenBuffers(1, wireHandle, 0)
        wireVbo = wireHandle[0]
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
    }

    /** Uploads the geometry; [uvs] may be null (live scan overlay). */
    fun uploadIfNeeded(mesh: MeshGeometry, uvs: FloatArray? = null) {
        val revision = mesh.positions.hashCode() * 31 + mesh.indices.size +
            (uvs?.contentHashCode() ?: 0)
        if (revision == uploadedRevision) return
        if (mesh.triangleCount == 0) {
            indexCount = 0
            wireIndexCount = 0
            return
        }
        val vertexCount = mesh.vertexCount
        val interleaved = FloatArray(vertexCount * 11)
        for (i in 0 until vertexCount) {
            val src = i * 3
            val dst = i * 11
            interleaved[dst] = mesh.positions[src]
            interleaved[dst + 1] = mesh.positions[src + 1]
            interleaved[dst + 2] = mesh.positions[src + 2]
            interleaved[dst + 3] = mesh.normals[src]
            interleaved[dst + 4] = mesh.normals[src + 1]
            interleaved[dst + 5] = mesh.normals[src + 2]
            interleaved[dst + 6] = mesh.colors[src]
            interleaved[dst + 7] = mesh.colors[src + 1]
            interleaved[dst + 8] = mesh.colors[src + 2]
            interleaved[dst + 9] = uvs?.getOrNull(i * 2) ?: 0f
            interleaved[dst + 10] = uvs?.getOrNull(i * 2 + 1) ?: 0f
        }
        val vertexBuffer: FloatBuffer =
            ByteBuffer.allocateDirect(interleaved.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .put(interleaved)
        vertexBuffer.position(0)
        val indexBuffer: IntBuffer =
            ByteBuffer.allocateDirect(mesh.indices.size * 4)
                .order(ByteOrder.nativeOrder())
                .asIntBuffer()
                .put(mesh.indices)
        indexBuffer.position(0)

        GLES30.glBindVertexArray(vao[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER, interleaved.size * 4, vertexBuffer,
            GLES30.GL_DYNAMIC_DRAW,
        )
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo[0])
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 4, indexBuffer,
            GLES30.GL_DYNAMIC_DRAW,
        )

        val stride = 11 * 4
        val positionLoc = program.attribute("aPosition")
        val normalLoc = program.attribute("aNormal")
        val colorLoc = program.attribute("aColor")
        val uvLoc = program.attribute("aTexCoord")
        GLES30.glEnableVertexAttribArray(positionLoc)
        GLES30.glVertexAttribPointer(positionLoc, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(normalLoc)
        GLES30.glVertexAttribPointer(normalLoc, 3, GLES30.GL_FLOAT, false, stride, 12)
        GLES30.glEnableVertexAttribArray(colorLoc)
        GLES30.glVertexAttribPointer(colorLoc, 3, GLES30.GL_FLOAT, false, stride, 24)
        if (uvLoc >= 0) {
            GLES30.glEnableVertexAttribArray(uvLoc)
            GLES30.glVertexAttribPointer(uvLoc, 2, GLES30.GL_FLOAT, false, stride, 36)
        }
        GLES30.glBindVertexArray(0)

        indexCount = mesh.indices.size
        uploadedRevision = revision
        uploadWireframe(mesh)
    }

    /** Uploads (or replaces) the baked albedo atlas. */
    fun setTexture(bitmap: Bitmap?) {
        if (bitmap == null) {
            useTexture = false
            return
        }
        val revision = System.identityHashCode(bitmap)
        if (revision == textureRevision && textureId != 0) {
            useTexture = true
            return
        }
        if (textureId == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            textureId = ids[0]
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        textureRevision = revision
        useTexture = true
    }

    private fun uploadWireframe(mesh: MeshGeometry) {
        if (mesh.indices.size > 3_000_000) {
            wireIndexCount = 0
            return
        }
        val edges = HashSet<Long>(mesh.indices.size)
        var i = 0
        while (i + 2 < mesh.indices.size) {
            val a = mesh.indices[i]
            val b = mesh.indices[i + 1]
            val c = mesh.indices[i + 2]
            edges.add(edgeKey(a, b)); edges.add(edgeKey(b, c)); edges.add(edgeKey(c, a))
            i += 3
        }
        val lineIndices = IntArray(edges.size * 2)
        var w = 0
        for (key in edges) {
            lineIndices[w++] = (key ushr 32).toInt()
            lineIndices[w++] = (key and 0xFFFF_FFFFL).toInt()
        }
        val buffer: IntBuffer = ByteBuffer.allocateDirect(lineIndices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asIntBuffer()
            .put(lineIndices)
        buffer.position(0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, wireVbo)
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER, lineIndices.size * 4, buffer, GLES30.GL_STATIC_DRAW,
        )
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        wireIndexCount = lineIndices.size
    }

    private fun edgeKey(a: Int, b: Int): Long {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return (lo.toLong() shl 32) or (hi.toLong() and 0xFFFF_FFFFL)
    }

    fun draw(
        viewProjection: FloatArray,
        model: FloatArray,
        color: FloatArray,
        wireframe: Boolean,
        timeSeconds: Float,
    ) {
        if (indexCount == 0) return
        program.use()
        GLES30.glUniformMatrix4fv(program.uniform("uViewProjection"), 1, false, viewProjection, 0)
        GLES30.glUniformMatrix4fv(program.uniform("uModel"), 1, false, model, 0)
        GLES30.glUniform4fv(program.uniform("uColor"), 1, color, 0)
        GLES30.glUniform1f(program.uniform("uTime"), timeSeconds)
        GLES30.glUniform1i(program.uniform("uMode"), if (wireframe) 1 else 0)
        GLES30.glUniform1i(program.uniform("uUseTexture"), if (useTexture && !wireframe) 1 else 0)
        if (useTexture) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
            GLES30.glUniform1i(program.uniform("uTexture"), 0)
        }
        GLES30.glBindVertexArray(vao[0])
        if (wireframe && wireIndexCount > 0) {
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, wireVbo)
            GLES30.glDrawElements(GLES30.GL_LINES, wireIndexCount, GLES30.GL_UNSIGNED_INT, 0)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo[0])
            GLES30.glEnable(GLES30.GL_CULL_FACE)
        } else {
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0)
        }
        GLES30.glBindVertexArray(0)
    }

    fun release() {
        GLES30.glDeleteBuffers(3, intArrayOf(vbo[0], ibo[0], wireVbo), 0)
        GLES30.glDeleteVertexArrays(1, vao, 0)
        if (textureId != 0) GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
        program.release()
    }
}
