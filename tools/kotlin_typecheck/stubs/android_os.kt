package android.os

object Build { const val MODEL: String = "stub" }
class Bundle {
    fun getString(key: String): String? = null
}
object SystemClock { fun elapsedRealtimeNanos(): Long = 0L }
