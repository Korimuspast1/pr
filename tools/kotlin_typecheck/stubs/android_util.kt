package android.util

object Log {
    @JvmStatic fun v(tag: String, msg: String): Int = 0
    @JvmStatic fun d(tag: String, msg: String): Int = 0
    @JvmStatic fun d(tag: String, msg: String, tr: Throwable): Int = 0
    @JvmStatic fun i(tag: String, msg: String): Int = 0
    @JvmStatic fun w(tag: String, msg: String): Int = 0
    @JvmStatic fun w(tag: String, msg: String, tr: Throwable): Int = 0
    @JvmStatic fun e(tag: String, msg: String): Int = 0
    @JvmStatic fun e(tag: String, msg: String, tr: Throwable): Int = 0
}

object Base64 {
    const val NO_WRAP: Int = 2
    @JvmStatic fun encodeToString(input: ByteArray, flags: Int): String = ""
    @JvmStatic fun decode(input: String, flags: Int): ByteArray = ByteArray(0)
}
