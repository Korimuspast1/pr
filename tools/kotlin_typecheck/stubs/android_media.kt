package android.media

class Image : java.io.Closeable {
    class Plane {
        val buffer: java.nio.ByteBuffer get() = java.nio.ByteBuffer.allocate(4)
        val rowStride: Int get() = 0
        val pixelStride: Int get() = 0
    }
    val planes: Array<Plane> get() = arrayOf(Plane())
    val width: Int get() = 0
    val height: Int get() = 0
    val format: Int get() = 0
    val timestamp: Long get() = 0
    override fun close() {}
}
