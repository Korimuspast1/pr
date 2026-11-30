package androidx.compose.ui.focus

/* Focus direction + managers used by Numera forms. */

class FocusDirection {
    companion object {
        @JvmStatic val Up: FocusDirection = FocusDirection()
        @JvmStatic val Down: FocusDirection = FocusDirection()
        @JvmStatic val Left: FocusDirection = FocusDirection()
        @JvmStatic val Right: FocusDirection = FocusDirection()
        @JvmStatic val Next: FocusDirection = FocusDirection()
        @JvmStatic val Previous: FocusDirection = FocusDirection()
        @JvmStatic val Enter: FocusDirection = FocusDirection()
        @JvmStatic val Exit: FocusDirection = FocusDirection()
    }
}

interface FocusManager {
    fun moveFocus(direction: FocusDirection): Boolean
    fun clearFocus(force: Boolean = false)
    fun requestFocus(): Boolean
}

interface SoftwareKeyboardController {
    fun show(): Boolean
    fun hide(): Boolean
}
