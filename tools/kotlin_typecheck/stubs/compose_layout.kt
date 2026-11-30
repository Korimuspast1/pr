package androidx.compose.foundation.layout

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

class PaddingValues(
    val start: Dp = Dp(0f),
    val top: Dp = Dp(0f),
    val end: Dp = Dp(0f),
    val bottom: Dp = Dp(0f),
) {
    constructor(all: Dp) : this(all, all, all, all)
    constructor(horizontal: Dp = Dp(0f), vertical: Dp = Dp(0f)) : this(horizontal, vertical, horizontal, vertical)
}

fun Modifier.padding(all: Dp): Modifier = this
fun Modifier.padding(horizontal: Dp = Dp(0f), vertical: Dp = Dp(0f)): Modifier = this
fun Modifier.padding(start: Dp = Dp(0f), top: Dp = Dp(0f), end: Dp = Dp(0f), bottom: Dp = Dp(0f)): Modifier = this
fun Modifier.padding(paddingValues: PaddingValues): Modifier = this
fun Modifier.size(size: Dp): Modifier = this
fun Modifier.size(width: Dp, height: Dp): Modifier = this
fun Modifier.width(width: Dp): Modifier = this
fun Modifier.height(height: Dp): Modifier = this
fun Modifier.fillMaxSize(fraction: Float = 1f): Modifier = this
fun Modifier.fillMaxWidth(fraction: Float = 1f): Modifier = this
fun Modifier.fillMaxHeight(fraction: Float = 1f): Modifier = this
fun Modifier.statusBarsPadding(): Modifier = this
fun Modifier.navigationBarsPadding(): Modifier = this
fun Modifier.aspectRatio(ratio: Float): Modifier = this
fun Modifier.offset(x: Dp = Dp(0f), y: Dp = Dp(0f)): Modifier = this
fun Modifier.weight(weight: Float, fill: Boolean = true): Modifier = this
fun Modifier.align(alignment: Alignment): Modifier = this
fun Modifier.align(alignment: Alignment.Vertical): Modifier = this
fun Modifier.align(alignment: Alignment.Horizontal): Modifier = this

class Arrangement() {
    companion object {
        @JvmStatic fun spacedBy(space: Dp): Arrangement = Arrangement()
        @JvmStatic fun spacedBy(space: Dp, alignment: Alignment.Vertical): Arrangement = Arrangement()
        @JvmStatic fun spacedBy(space: Dp, alignment: Alignment.Horizontal): Arrangement = Arrangement()
        @JvmStatic val Start: Arrangement = Arrangement()
        @JvmStatic val Center: Arrangement = Arrangement()
        @JvmStatic val End: Arrangement = Arrangement()
        @JvmStatic val SpaceBetween: Arrangement = Arrangement()
        @JvmStatic val Top: Arrangement = Arrangement()
        @JvmStatic val Bottom: Arrangement = Arrangement()
    }
}

@Composable fun Box(modifier: Modifier = Modifier.INSTANCE) {}
@Composable fun Box(modifier: Modifier = Modifier.INSTANCE, contentAlignment: Alignment = Alignment.TopStart, propagateMinConstraints: Boolean = false, content: @Composable BoxScope.() -> Unit) {}
@Composable fun Column(modifier: Modifier = Modifier.INSTANCE, verticalArrangement: Arrangement = Arrangement.Top, horizontalAlignment: Alignment.Horizontal = Alignment.Start, content: @Composable ColumnScope.() -> Unit) {}
@Composable fun Row(modifier: Modifier = Modifier.INSTANCE, horizontalArrangement: Arrangement = Arrangement.Start, verticalAlignment: Alignment.Vertical = Alignment.Top, content: @Composable RowScope.() -> Unit) {}
@Composable fun Spacer(modifier: Modifier) {}
