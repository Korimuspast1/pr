package androidx.compose.animation.core

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf

interface FiniteAnimationSpec<T>
interface DurationBasedAnimationSpec<T> : FiniteAnimationSpec<T>

class TweenSpec<T>(val durationMillis: Int = 300, val delayMillis: Int = 0) : DurationBasedAnimationSpec<T>
class InfiniteRepeatableSpec<T>(val animation: DurationBasedAnimationSpec<T>, val repeatMode: RepeatMode) : FiniteAnimationSpec<T>

enum class RepeatMode { Restart, Reverse }

fun <T> tween(durationMillis: Int = 300, delayMillis: Int = 0): TweenSpec<T> = TweenSpec(durationMillis, delayMillis)
fun <T> infiniteRepeatable(animation: DurationBasedAnimationSpec<T>, repeatMode: RepeatMode = RepeatMode.Restart): InfiniteRepeatableSpec<T> =
    InfiniteRepeatableSpec(animation, repeatMode)


class InfiniteTransition {
    fun animateFloat(
        initialValue: Float,
        targetValue: Float,
        animationSpec: InfiniteRepeatableSpec<Float>,
        label: String = "",
    ): State<Float> = mutableStateOf(initialValue)

    fun animateColor(
        initialValue: androidx.compose.ui.graphics.Color,
        targetValue: androidx.compose.ui.graphics.Color,
        animationSpec: InfiniteRepeatableSpec<androidx.compose.ui.graphics.Color>,
        label: String = "",
    ): State<androidx.compose.ui.graphics.Color> = mutableStateOf(initialValue)
}

@Composable
fun rememberInfiniteTransition(label: String = ""): InfiniteTransition = InfiniteTransition()

@Composable
fun animateFloatAsState(
    targetValue: Float,
    animationSpec: FiniteAnimationSpec<Float> = tween(),
    label: String = "",
): State<Float> = mutableStateOf(targetValue)

@Composable
fun animateColorAsState(
    targetValue: androidx.compose.ui.graphics.Color,
    animationSpec: FiniteAnimationSpec<androidx.compose.ui.graphics.Color> = tween(),
    label: String = "",
): State<androidx.compose.ui.graphics.Color> = mutableStateOf(targetValue)

fun InfiniteTransition.animateFloat(
    initialValue: Float,
    targetValue: Float,
    animationSpec: FiniteAnimationSpec<Float> = tween(),
    label: String = "",
): State<Float> = mutableStateOf(initialValue)
