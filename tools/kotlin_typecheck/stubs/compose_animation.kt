package androidx.compose.animation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

class EnterTransition
class ExitTransition

fun fadeIn(animationSpec: androidx.compose.animation.core.FiniteAnimationSpec<Float> = androidx.compose.animation.core.tween()): EnterTransition = EnterTransition()
fun fadeOut(animationSpec: androidx.compose.animation.core.FiniteAnimationSpec<Float> = androidx.compose.animation.core.tween()): ExitTransition = ExitTransition()

@Composable
fun AnimatedVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier.INSTANCE,
    enter: EnterTransition = fadeIn(),
    exit: ExitTransition = fadeOut(),
    content: Function0<Unit>,
) {}

@Composable
fun animateColorAsState(
    targetValue: androidx.compose.ui.graphics.Color,
    animationSpec: androidx.compose.animation.core.FiniteAnimationSpec<androidx.compose.ui.graphics.Color> = androidx.compose.animation.core.tween(),
    label: String = "",
): androidx.compose.runtime.State<androidx.compose.ui.graphics.Color> =
    androidx.compose.runtime.mutableStateOf(targetValue)
