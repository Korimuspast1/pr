package androidx.compose.ui

/*
 * Real Compose: `interface Modifier` whose *companion object implements
 * Modifier*. That is why `Modifier` the default argument is a value, not a type
 * reference — mirroring it exactly avoids a whole class of false positives.
 */
interface Modifier {
    fun then(other: Modifier): Modifier = this

    companion object : Modifier {
        @JvmStatic val INSTANCE: Modifier get() = this
    }
}

fun Modifier.plus(other: Modifier): Modifier = this

class Alignment {
    interface Vertical
    interface Horizontal
    companion object {
        @JvmStatic val TopStart: Alignment = Alignment()
        @JvmStatic val TopCenter: Alignment = Alignment()
        @JvmStatic val TopEnd: Alignment = Alignment()
        @JvmStatic val CenterStart: Alignment = Alignment()
        @JvmStatic val Center: Alignment = Alignment()
        @JvmStatic val CenterEnd: Alignment = Alignment()
        @JvmStatic val BottomStart: Alignment = Alignment()
        @JvmStatic val BottomCenter: Alignment = Alignment()
        @JvmStatic val BottomEnd: Alignment = Alignment()
        @JvmStatic val Top: Vertical = object : Vertical {}
        @JvmStatic val CenterVertically: Vertical = object : Vertical {}
        @JvmStatic val Bottom: Vertical = object : Vertical {}
        @JvmStatic val Start: Horizontal = object : Horizontal {}
        @JvmStatic val CenterHorizontally: Horizontal = object : Horizontal {}
        @JvmStatic val End: Horizontal = object : Horizontal {}
    }
}
