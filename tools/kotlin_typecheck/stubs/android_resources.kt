package android.content.res

open class Resources {
    open fun getIdentifier(name: String, defType: String, defPackage: String): Int = 0
    fun openRawResource(id: Int): java.io.InputStream = java.io.InputStream.nullInputStream()
}
