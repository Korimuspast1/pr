package android.content

open class Context {
    open val packageName: String get() = ""
    open val resources: android.content.res.Resources get() = throw UnsupportedOperationException()
    open val filesDir: java.io.File get() = java.io.File("/tmp")
    fun getSystemService(name: String): Any? = null
    val applicationContext: Context get() = this
    companion object { const val SENSOR_SERVICE: String = "sensor" }
}

open class Intent {
    var type: String = ""
    constructor(action: String)
    constructor()
    fun putExtra(key: String, value: android.net.Uri) {}
    fun putExtra(key: String, value: String) {}
    fun putParcelableArrayListExtra(key: String, value: java.util.ArrayList<android.net.Uri>) {}
    fun addFlags(flags: Int) {}
    fun setFlags(flags: Int) {}
    companion object {
        const val ACTION_SEND: String = "android.intent.action.SEND"
        const val ACTION_SEND_MULTIPLE: String = "android.intent.action.SEND_MULTIPLE"
        const val EXTRA_STREAM: String = "android.intent.extra.STREAM"
        const val EXTRA_SUBJECT: String = "android.intent.extra.SUBJECT"
        const val FLAG_GRANT_READ_URI_PERMISSION: Int = 1
        const val FLAG_ACTIVITY_NEW_TASK: Int = 2
        @JvmStatic fun createChooser(target: Intent, title: String): Intent = target
    }
}
