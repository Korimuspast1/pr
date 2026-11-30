package android.opengl

import android.graphics.Bitmap
import java.nio.Buffer

object GLES30 {
    const val GL_CULL_FACE: Int = 1
    const val GL_BACK: Int = 2
    const val GL_FRONT: Int = 3
    const val GL_FRONT_AND_BACK: Int = 4
    const val GL_DEPTH_TEST: Int = 5
    const val GL_LEQUAL: Int = 6
    const val GL_BLEND: Int = 7
    const val GL_SRC_ALPHA: Int = 8
    const val GL_ONE_MINUS_SRC_ALPHA: Int = 9
    const val GL_ONE: Int = 10
    const val GL_COLOR_BUFFER_BIT: Int = 11
    const val GL_DEPTH_BUFFER_BIT: Int = 12
    const val GL_VERTEX_SHADER: Int = 13
    const val GL_FRAGMENT_SHADER: Int = 14
    const val GL_COMPILE_STATUS: Int = 15
    const val GL_LINK_STATUS: Int = 16
    const val GL_ARRAY_BUFFER: Int = 17
    const val GL_ELEMENT_ARRAY_BUFFER: Int = 18
    const val GL_STATIC_DRAW: Int = 19
    const val GL_DYNAMIC_DRAW: Int = 20
    const val GL_FLOAT: Int = 21
    const val GL_UNSIGNED_INT: Int = 22
    const val GL_UNSIGNED_SHORT: Int = 23
    const val GL_UNSIGNED_BYTE: Int = 24
    const val GL_TRIANGLES: Int = 25
    const val GL_LINES: Int = 26
    const val GL_POINTS: Int = 27
    const val GL_TRIANGLE_STRIP: Int = 28
    const val GL_TEXTURE_2D: Int = 29
    const val GL_TEXTURE0: Int = 30
    const val GL_TEXTURE_MIN_FILTER: Int = 31
    const val GL_TEXTURE_MAG_FILTER: Int = 32
    const val GL_TEXTURE_WRAP_S: Int = 33
    const val GL_TEXTURE_WRAP_T: Int = 34
    const val GL_LINEAR: Int = 35
    const val GL_LINEAR_MIPMAP_LINEAR: Int = 36
    const val GL_CLAMP_TO_EDGE: Int = 37
    const val GL_CW: Int = 38
    const val GL_CCW: Int = 39

    @JvmStatic fun glClearColor(r: Float, g: Float, b: Float, a: Float) {}
    @JvmStatic fun glClear(mask: Int) {}
    @JvmStatic fun glEnable(c: Int) {}
    @JvmStatic fun glDisable(c: Int) {}
    @JvmStatic fun glDepthFunc(f: Int) {}
    @JvmStatic fun glDepthMask(b: Boolean) {}
    @JvmStatic fun glBlendFunc(a: Int, b: Int) {}
    @JvmStatic fun glFrontFace(m: Int) {}
    @JvmStatic fun glCullFace(m: Int) {}
    @JvmStatic fun glViewport(x: Int, y: Int, w: Int, h: Int) {}
    @JvmStatic fun glGenVertexArrays(n: Int, a: IntArray, o: Int) {}
    @JvmStatic fun glBindVertexArray(a: Int) {}
    @JvmStatic fun glDeleteVertexArrays(n: Int, a: IntArray, o: Int) {}
    @JvmStatic fun glGenBuffers(n: Int, a: IntArray, o: Int) {}
    @JvmStatic fun glBindBuffer(t: Int, b: Int) {}
    @JvmStatic fun glBufferData(t: Int, size: Int, data: Buffer?, usage: Int) {}
    @JvmStatic fun glDeleteBuffers(n: Int, a: IntArray, o: Int) {}
    @JvmStatic fun glEnableVertexAttribArray(i: Int) {}
    @JvmStatic fun glVertexAttribPointer(i: Int, size: Int, type: Int, norm: Boolean, stride: Int, off: Int) {}
    @JvmStatic fun glVertexAttribPointer(i: Int, size: Int, type: Int, norm: Boolean, stride: Int, off: Buffer?) {}
    @JvmStatic fun glDrawElements(mode: Int, count: Int, type: Int, off: Int) {}
    @JvmStatic fun glDrawArrays(mode: Int, first: Int, count: Int) {}
    @JvmStatic fun glUniformMatrix4fv(loc: Int, count: Int, transpose: Boolean, v: FloatArray, off: Int) {}
    @JvmStatic fun glUniform4fv(loc: Int, count: Int, v: FloatArray, off: Int) {}
    @JvmStatic fun glUniform4f(loc: Int, a: Float, b: Float, c: Float, d: Float) {}
    @JvmStatic fun glUniform3fv(loc: Int, count: Int, v: FloatArray, off: Int) {}
    @JvmStatic fun glUniform1f(loc: Int, v: Float) {}
    @JvmStatic fun glUniform1i(loc: Int, v: Int) {}
    @JvmStatic fun glUseProgram(p: Int) {}
    @JvmStatic fun glCreateProgram(): Int = 0
    @JvmStatic fun glAttachShader(p: Int, s: Int) {}
    @JvmStatic fun glLinkProgram(p: Int) {}
    @JvmStatic fun glGetProgramiv(p: Int, param: Int, out: IntArray, off: Int) {}
    @JvmStatic fun glGetProgramInfoLog(p: Int): String = ""
    @JvmStatic fun glDeleteProgram(p: Int) {}
    @JvmStatic fun glCreateShader(t: Int): Int = 0
    @JvmStatic fun glShaderSource(s: Int, src: String) {}
    @JvmStatic fun glCompileShader(s: Int) {}
    @JvmStatic fun glGetShaderiv(s: Int, param: Int, out: IntArray, off: Int) {}
    @JvmStatic fun glGetShaderInfoLog(s: Int): String = ""
    @JvmStatic fun glDeleteShader(s: Int) {}
    @JvmStatic fun glGetUniformLocation(p: Int, name: String): Int = 0
    @JvmStatic fun glGetAttribLocation(p: Int, name: String): Int = 0
    @JvmStatic fun glActiveTexture(t: Int) {}
    @JvmStatic fun glBindTexture(t: Int, id: Int) {}
    @JvmStatic fun glGenTextures(n: Int, a: IntArray, o: Int) {}
    @JvmStatic fun glDeleteTextures(n: Int, a: IntArray, o: Int) {}
    @JvmStatic fun glTexParameteri(t: Int, p: Int, v: Int) {}
    @JvmStatic fun glGenerateMipmap(t: Int) {}
}

object GLES20 { const val GL_TEXTURE_EXTERNAL_OES: Int = 36197 }
object GLES11Ext { const val GL_TEXTURE_EXTERNAL_OES: Int = 36197 }

object GLUtils {
    @JvmStatic fun texImage2D(target: Int, level: Int, bitmap: Bitmap, border: Int) {}
}

class GLSurfaceView(context: android.content.Context) : android.view.View() {
    interface Renderer {
        fun onSurfaceCreated(gl: javax.microedition.khronos.opengles.GL10?, config: javax.microedition.khronos.egl.EGLConfig?)
        fun onSurfaceChanged(gl: javax.microedition.khronos.opengles.GL10?, width: Int, height: Int)
        fun onDrawFrame(gl: javax.microedition.khronos.opengles.GL10?)
    }
    var preserveEGLContextOnPause: Boolean = false
    var renderMode: Int = 0
    var renderer: Renderer = object : Renderer {
        override fun onSurfaceCreated(gl: javax.microedition.khronos.opengles.GL10?, config: javax.microedition.khronos.egl.EGLConfig?) {}
        override fun onSurfaceChanged(gl: javax.microedition.khronos.opengles.GL10?, width: Int, height: Int) {}
        override fun onDrawFrame(gl: javax.microedition.khronos.opengles.GL10?) {}
    }
    fun setEGLContextClientVersion(v: Int) {}
    fun setEGLConfigChooser(r: Int, g: Int, b: Int, a: Int, depth: Int, stencil: Int) {}
    fun onResume() {}
    fun onPause() {}
    companion object {
        const val RENDERMODE_CONTINUOUSLY: Int = 0
        const val RENDERMODE_WHEN_DIRTY: Int = 1
    }
}
