package android.graphics

class Bitmap {
    enum class Config { ARGB_8888, ALPHA_8 }
    companion object { @JvmStatic fun createBitmap(w: Int, h: Int, c: Config): Bitmap = Bitmap() }
    fun copyPixelsFromBuffer(b: java.nio.Buffer) {}
    fun copyPixelsToBuffer(b: java.nio.Buffer) {}
    fun setPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {}
    fun recycle() {}
    val width: Int get() = 0
    val height: Int get() = 0
}

object BitmapFactory {
    @JvmStatic fun decodeByteArray(data: ByteArray, offset: Int, length: Int): Bitmap? = null
}

class Color {
    companion object {
        const val TRANSPARENT: Int = 0
        const val BLACK: Int = 1
        const val WHITE: Int = 2
    }
}

class ImageFormat { companion object { const val DEPTH16: Int = 17 } }
