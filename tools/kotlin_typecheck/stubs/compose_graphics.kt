package androidx.compose.ui.graphics

import androidx.compose.ui.geometry.Offset

interface Shape

class Color(val argb: Long) {
    constructor(r: Float, g: Float, b: Float, a: Float = 1f) : this(0)
    constructor(r: Int, g: Int, b: Int, a: Int = 255) : this(0)
    fun copy(alpha: Float = 1f): Color = this
    fun toArgb(): Int = 0
    companion object {
        @JvmStatic val Black: Color = Color(0)
        @JvmStatic val White: Color = Color(0)
        @JvmStatic val Transparent: Color = Color(0)
        @JvmStatic val Unspecified: Color = Color(0)
    }
}

open class Brush {
    companion object {
        @JvmStatic fun linearGradient(colors: List<Color>, start: Offset = Offset.Zero, end: Offset = Offset.Zero, tileMode: TileMode = TileMode.Clamp): Brush = Brush()
        @JvmStatic fun verticalGradient(colors: List<Color>, startY: Float = 0f, endY: Float = Float.POSITIVE_INFINITY): Brush = Brush()
        @JvmStatic fun horizontalGradient(colors: List<Color>): Brush = Brush()
        @JvmStatic fun radialGradient(colors: List<Color>, center: Offset = Offset.Zero, radius: Float = Float.POSITIVE_INFINITY): Brush = Brush()
        @JvmStatic fun sweepGradient(colors: List<Color>, center: Offset = Offset.Zero): Brush = Brush()
    }
}

class Path

class StrokeCap {
    companion object {
        @JvmStatic val Butt: StrokeCap = StrokeCap()
        @JvmStatic val Round: StrokeCap = StrokeCap()
        @JvmStatic val Square: StrokeCap = StrokeCap()
    }
}

class Stroke(val width: Float = 0f, val cap: StrokeCap = StrokeCap.Butt)
