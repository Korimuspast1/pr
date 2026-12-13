package android.os

object Build {
    const val MODEL: String = "stub"
    object VERSION { val SDK_INT: Int = 34 }
    object VERSION_CODES {
        const val P: Int = 28
        const val Q: Int = 29
    }
}
class Bundle {
    fun getString(key: String): String? = null
    fun getString(key: String, defValue: String): String = defValue
}
object SystemClock {
    fun elapsedRealtimeNanos(): Long = 0L
    fun elapsedRealtime(): Long = 0L
}
