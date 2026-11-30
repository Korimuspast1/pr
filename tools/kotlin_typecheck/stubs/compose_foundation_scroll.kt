package androidx.compose.foundation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/* Scroll state + scroll modifiers + window insets (foundation package). */

class ScrollState {
    val value: Int get() = 0
    val maxValue: Int get() = 0
    val isScrollInProgress: Boolean get() = false
}

@Composable
fun rememberScrollState(): ScrollState = ScrollState()

fun Modifier.verticalScroll(state: ScrollState, enabled: Boolean = true): Modifier = this
fun Modifier.horizontalScroll(state: ScrollState, enabled: Boolean = true): Modifier = this

fun Modifier.imePadding(): Modifier = this
fun Modifier.systemBarsPadding(): Modifier = this
fun Modifier.safeDrawingPadding(): Modifier = this
fun Modifier.heightIn(min: Dp = Dp(0f), max: Dp = Dp(0f)): Modifier = this
fun Modifier.widthIn(min: Dp = Dp(0f), max: Dp = Dp(0f)): Modifier = this
fun Modifier.requiredHeight(height: Dp): Modifier = this
fun Modifier.requiredWidth(width: Dp): Modifier = this
fun Modifier.requiredSize(size: Dp): Modifier = this
fun Modifier.requiredSize(width: Dp, height: Dp): Modifier = this
