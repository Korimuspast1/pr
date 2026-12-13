package androidx.compose.foundation

import androidx.compose.foundation.shape.Shape
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Stroke
import androidx.compose.ui.graphics.StrokeCap

class DrawScope {
    val size: Size get() = Size(0f, 0f)
    fun drawLine(color: Color, start: Offset, end: Offset, strokeWidth: Float = 0f, cap: StrokeCap = StrokeCap.Butt) {}
    fun drawCircle(color: Color, radius: Float, center: Offset = Offset.Zero, style: Stroke? = null) {}
    fun drawCircle(brush: Brush, radius: Float, center: Offset = Offset.Zero) {}
    fun drawArc(color: Color, startAngle: Float, sweepAngle: Float, useCenter: Boolean, style: Stroke? = null) {}
    fun drawArc(brush: Brush, startAngle: Float, sweepAngle: Float, useCenter: Boolean, style: Stroke? = null) {}
    fun drawRoundRect(color: Color, size: Size, cornerRadius: CornerRadius, topLeft: Offset = Offset.Zero) {}
}


fun Modifier.background(color: Color): Modifier = this
fun Modifier.background(brush: Brush): Modifier = this
fun Modifier.clickable(enabled: Boolean = true, onClick: () -> Unit): Modifier = this

object LazyListScope

@Composable fun LazyColumn(
    modifier: Modifier = Modifier.INSTANCE,
    verticalArrangement: Arrangement = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: LazyListScope.() -> Unit,
) {}

fun LazyListScope.item(content: @Composable () -> Unit) {}
fun <T> LazyListScope.items(items: List<T>, itemContent: @Composable (T) -> Unit) {}

class ScrollState { var value: Int = 0 }
fun Modifier.verticalScroll(state: ScrollState): Modifier = this
@Composable fun rememberScrollState(initial: Int = 0): ScrollState = ScrollState()
