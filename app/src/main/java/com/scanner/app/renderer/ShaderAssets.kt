package com.scanner.app.renderer

import android.content.Context
import android.opengl.GLES30
import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Loads GLSL programs from `res/raw`.
 *
 * Android derives `R.raw.<name>` from the part before the first dot, so
 * `mesh.vert` and `mesh.frag` would both collapse to `R.raw.mesh`. Every raw
 * shader therefore uses a unique `*_vert.glsl` / `*_frag.glsl` filename.
 */
object ShaderAssets {
    const val meshVertex = "mesh_vert.glsl"
    const val meshFragment = "mesh_frag.glsl"
    const val radarVertex = "radar_vert.glsl"
    const val radarFragment = "radar_frag.glsl"
    const val cameraVertex = "camera_bg_vert.glsl"
    const val cameraFragment = "camera_bg_frag.glsl"
    const val lineVertex = "line_vert.glsl"
    const val lineFragment = "line_frag.glsl"

    /** Resource entry name (`R.raw.*`) corresponding to [asset]. */
    fun resourceName(asset: String): String = asset.substringBefore('.')

    /** Reads a GLSL source file from `res/raw` (Android strips everything from the first dot). */
    fun readSource(context: Context, asset: String): String {
        val resId = context.resources.getIdentifier(resourceName(asset), "raw", context.packageName)
        require(resId != 0) { "missing res/raw/$asset" }
        return context.resources.openRawResource(resId).use { input ->
            BufferedReader(InputStreamReader(input)).readText()
        }
    }
}

class ShaderProgram private constructor(val id: Int) {

    fun use() = GLES30.glUseProgram(id)

    fun uniform(name: String): Int = GLES30.glGetUniformLocation(id, name)

    fun attribute(name: String): Int = GLES30.glGetAttribLocation(id, name)

    fun release() = GLES30.glDeleteProgram(id)

    companion object {
        private const val TAG = "ShaderProgram"
        private const val MAX_LOG = 4096

        fun create(context: Context, vertexAsset: String, fragmentAsset: String): ShaderProgram {
            val vertex = compile(GLES30.GL_VERTEX_SHADER, load(context, vertexAsset), vertexAsset)
            val fragment =
                compile(GLES30.GL_FRAGMENT_SHADER, load(context, fragmentAsset), fragmentAsset)
            val program = GLES30.glCreateProgram()
            GLES30.glAttachShader(program, vertex)
            GLES30.glAttachShader(program, fragment)
            GLES30.glLinkProgram(program)
            val status = IntArray(1)
            GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES30.glGetProgramInfoLog(program)
                Log.e(TAG, "link failed ($vertexAsset + $fragmentAsset): $log")
                GLES30.glDeleteProgram(program)
                throw IllegalStateException("Shader link failed: $log")
            }
            GLES30.glDeleteShader(vertex)
            GLES30.glDeleteShader(fragment)
            return ShaderProgram(program)
        }

        private fun compile(type: Int, source: String, name: String): Int {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val status = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES30.glGetShaderInfoLog(shader)
                Log.e(TAG, "compile failed ($name): $log")
                GLES30.glDeleteShader(shader)
                throw IllegalStateException("Shader compile failed ($name): $log")
            }
            return shader
        }

        fun load(context: Context, asset: String): String {
            val resId = context.resources.getIdentifier(
                ShaderAssets.resourceName(asset),
                "raw",
                context.packageName,
            )
            require(resId != 0) { "missing res/raw/$asset" }
            return context.resources.openRawResource(resId).use { input ->
                BufferedReader(InputStreamReader(input)).readText()
            }
        }
    }
}
