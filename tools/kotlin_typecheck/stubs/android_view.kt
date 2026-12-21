package android.view

interface ViewParent

open class View(context: android.content.Context = android.content.Context()) {
    companion object {
        const val LAYER_TYPE_NONE: Int = 0
        const val LAYER_TYPE_SOFTWARE: Int = 1
        const val LAYER_TYPE_HARDWARE: Int = 2
    }
    open val width: Int get() = 0
    open val height: Int get() = 0
    val context: android.content.Context get() = android.content.Context()
    val parent: ViewParent? get() = null
    val isInEditMode: Boolean get() = false
    fun setLayerType(layerType: Int, paint: Any?) {}
}

open class ViewGroup(context: android.content.Context) : View(context), ViewParent {
    var clipChildren: Boolean = true
}

class Window {
    var statusBarColor: Int = 0
    var navigationBarColor: Int = 0
}
