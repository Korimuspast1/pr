package androidx.compose.ui.unit

/**
 * Mirrors Compose: `Dp.toPx()` is a member of `Density`, which `DrawScope`
 * implements. A top-level `Dp.toPx()` would be a false positive.
 */
interface Density {
    fun Dp.toPx(): Float
    fun Int.toDp(): Dp = Dp(this.toFloat())
}

@JvmInline value class Dp(val value: Float) {
    operator fun compareTo(other: Dp): Int = value.compareTo(other.value)
}

@JvmInline value class TextUnit(val value: Float) {
    companion object { @JvmStatic val Unspecified: TextUnit = TextUnit(Float.NaN) }
}

val Int.dp: Dp get() = Dp(this.toFloat())
val Float.dp: Dp get() = Dp(this)
val Double.dp: Dp get() = Dp(this.toFloat())

operator fun Dp.times(other: Float): Dp = Dp(this.value * other)
operator fun Dp.times(other: Int): Dp = Dp(this.value * other)
operator fun Dp.div(other: Float): Dp = Dp(this.value / other)
operator fun Dp.plus(other: Dp): Dp = Dp(this.value + other.value)
operator fun Dp.minus(other: Dp): Dp = Dp(this.value - other.value)

class IntSize(val width: Int, val height: Int)
val Int.sp: TextUnit get() = TextUnit(this.toFloat())
val Float.sp: TextUnit get() = TextUnit(this)
val Double.sp: TextUnit get() = TextUnit(this.toFloat())
val Int.em: TextUnit get() = TextUnit(this.toFloat())
