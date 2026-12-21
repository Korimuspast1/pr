package androidx.compose.foundation

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

// Scrolling
class ScrollState(val value: Int) {
    val isScrollInProgress: Boolean get() = false
    suspend fun scrollTo(value: Int) {}
    suspend fun animateScrollTo(value: Int) {}
}
@Composable
fun rememberScrollState(initial: Int = 0): ScrollState = ScrollState(initial)
fun Modifier.verticalScroll(state: ScrollState, enabled: Boolean = true, reverseScrolling: Boolean = false): Modifier = this
fun Modifier.horizontalScroll(state: ScrollState, enabled: Boolean = true): Modifier = this

// Interaction / indication overloads
fun Modifier.clickable(onClick: () -> Unit): Modifier = this
fun Modifier.clickable(enabled: Boolean, onClickLabel: String?, role: androidx.compose.ui.semantics.Role?, onClick: () -> Unit): Modifier = this

// Image (bitmap overload used by QR screen)
@Composable
fun Image(
    bitmap: ImageBitmap,
    contentDescription: String?,
    modifier: Modifier = Modifier.INSTANCE,
    alignment: androidx.compose.ui.Alignment = androidx.compose.ui.Alignment.Center,
    contentScale: ContentScale = ContentScale.Fit,
    alpha: Float = 1f,
    colorFilter: androidx.compose.ui.graphics.ColorFilter? = null,
) {}

// BasicText
@Composable
fun BasicText(text: String, modifier: Modifier = Modifier.INSTANCE, style: androidx.compose.ui.text.TextStyle = androidx.compose.ui.text.TextStyle()) {}

// LazyRow
@Composable
fun LazyRow(
    modifier: Modifier = Modifier.INSTANCE,
    horizontalArrangement: androidx.compose.foundation.layout.Arrangement = androidx.compose.foundation.layout.Arrangement.Start,
    content: LazyListScope.() -> Unit,
) {}

// LazyVerticalGrid
class GridCells
@Composable
fun LazyVerticalGrid(
    columns: GridCells,
    modifier: Modifier = Modifier.INSTANCE,
    content: LazyListScope.() -> Unit,
) {}

object GridCellsObject {
    fun Fixed(count: Int): GridCells = GridCells()
    fun Adaptive(minSize: androidx.compose.ui.unit.Dp): GridCells = GridCells()
}

// progress indicator semantics
fun Modifier.progressSemantics(progress: Float = 0f, range: ClosedFloatingPointRange<Float> = 0f..1f): Modifier = this

// Background with shape
fun Modifier.background(color: Color, shape: androidx.compose.foundation.shape.Shape): Modifier = this
fun Modifier.background(brush: Brush, shape: androidx.compose.foundation.shape.Shape, alpha: Float = 1f): Modifier = this
fun Modifier.border(width: androidx.compose.ui.unit.Dp, color: Color, shape: androidx.compose.foundation.shape.Shape): Modifier = this
fun Modifier.border(width: androidx.compose.ui.unit.Dp, brush: Brush, shape: androidx.compose.foundation.shape.Shape): Modifier = this
