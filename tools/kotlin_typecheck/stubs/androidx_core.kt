package androidx.core.view

object WindowCompat {
    @JvmStatic
    fun getInsetsController(window: android.view.Window, view: android.view.View): WindowInsetsControllerCompat =
        WindowInsetsControllerCompat()
}

class WindowInsetsControllerCompat {
    var isAppearanceLightStatusBars: Boolean = false
    var isAppearanceLightNavigationBars: Boolean = false
}
