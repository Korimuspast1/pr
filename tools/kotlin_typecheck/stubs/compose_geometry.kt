package androidx.compose.ui.geometry

data class Offset(val x: Float, val y: Float) {
    companion object { @JvmStatic val Zero: Offset = Offset(0f, 0f) }
    operator fun plus(o: Offset): Offset = Offset(x + o.x, y + o.y)
    operator fun minus(o: Offset): Offset = Offset(x - o.x, y - o.y)
    operator fun times(f: Float): Offset = Offset(x * f, y * f)
}

data class Size(val width: Float, val height: Float) {
    val minDimension: Float get() = kotlin.math.min(width, height)
    val maxDimension: Float get() = kotlin.math.max(width, height)

    companion object { @JvmStatic val Zero: Size = Size(0f, 0f) }
}

data class CornerRadius(val x: Float, val y: Float) {
    constructor(radius: Float) : this(radius, radius)

    companion object { @JvmStatic val Zero: CornerRadius = CornerRadius(0f, 0f) }
}
