package androidx.compose.ui.graphics.drawscope

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density

abstract class DrawStyle
class Fill(val alpha: Float = 1f) : DrawStyle()
class Stroke(val width: Float = 0f, val cap: StrokeCap = StrokeCap.Butt) : DrawStyle()

abstract class DrawScope : Density {
    val size: Size get() = Size(0f, 0f)
    override fun Dp.toPx(): Float = this.value
    fun drawLine(color: Color, start: Offset, end: Offset, strokeWidth: Float = 0f, cap: StrokeCap = StrokeCap.Butt) {}
    fun drawCircle(color: Color, radius: Float, center: Offset = Offset.Zero, style: DrawStyle = Fill()) {}
    fun drawCircle(brush: androidx.compose.ui.graphics.Brush, radius: Float, center: Offset = Offset.Zero) {}
    fun drawArc(color: Color, startAngle: Float, sweepAngle: Float, useCenter: Boolean, style: DrawStyle = Fill()) {}
    fun drawArc(brush: androidx.compose.ui.graphics.Brush, startAngle: Float, sweepAngle: Float, useCenter: Boolean, style: DrawStyle = Fill()) {}
    fun drawRoundRect(
        color: Color,
        size: Size,
        cornerRadius: androidx.compose.ui.geometry.CornerRadius,
        topLeft: Offset = Offset.Zero,
        style: DrawStyle = Fill(),
    ) {}
    fun drawRect(
        color: Color,
        topLeft: Offset = Offset.Zero,
        size: Size = this.size,
        alpha: Float = 1f,
        style: DrawStyle = Fill(),
    ) {}
    fun drawRect(
        brush: androidx.compose.ui.graphics.Brush,
        topLeft: Offset = Offset.Zero,
        size: Size = this.size,
        alpha: Float = 1f,
        style: DrawStyle = Fill(),
    ) {}
    fun translate(left: Float = 0f, top: Float = 0f, block: DrawScope.() -> Unit) {}
    fun rotate(degrees: Float, pivot: Offset = Offset.Zero, block: DrawScope.() -> Unit) {}
    fun scale(scaleX: Float, scaleY: Float, pivot: Offset = Offset.Zero, block: DrawScope.() -> Unit) {}
    fun withTransform(transformBlock: () -> Unit, drawBlock: DrawScope.() -> Unit) {}
}
