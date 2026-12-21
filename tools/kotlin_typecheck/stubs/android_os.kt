package android.os

object Build {
    const val MODEL: String = "stub"
    val SUPPORTED_ABIS: Array<String> = arrayOf("arm64-v8a", "armeabi-v7a", "x86_64")
}
class Bundle {
    fun getString(key: String, defaultValue: String? = null): String? = defaultValue
    fun getStringArrayList(key: String): java.util.ArrayList<String>? = null
    fun getBoolean(key: String, defaultValue: Boolean = false): Boolean = defaultValue
    fun getInt(key: String, defaultValue: Int = 0): Int = defaultValue
}
object SystemClock { fun elapsedRealtimeNanos(): Long = 0L }
