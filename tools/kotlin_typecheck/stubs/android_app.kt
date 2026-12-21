package android.app

import android.content.Intent

open class Application : android.content.Context() {
    open fun onCreate() {}
    fun startActivity(intent: Intent) {}
}

open class Activity : android.content.Context() {
    val window: android.view.Window get() = android.view.Window()
    open fun onCreate(savedInstanceState: android.os.Bundle?) {}
    open fun onResume() {}
    open fun onPause() {}
    open fun onDestroy() {}
    fun startActivity(intent: Intent) {}
    fun finish() {}
    companion object {
        const val RESULT_OK: Int = -1
        const val RESULT_CANCELED: Int = 0
    }
}
