package androidx.compose.foundation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope

@Composable
fun Canvas(modifier: Modifier = Modifier.INSTANCE, onDraw: DrawScope.() -> Unit) {}

fun Modifier.border(
    width: androidx.compose.ui.unit.Dp,
    brush: BorderStroke,
    shape: androidx.compose.foundation.shape.Shape? = null,
): Modifier = this

fun Modifier.border(
    width: androidx.compose.ui.unit.Dp,
    color: androidx.compose.ui.graphics.Color,
    shape: androidx.compose.foundation.shape.Shape? = null,
): Modifier = this
