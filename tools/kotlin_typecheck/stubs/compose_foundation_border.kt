package androidx.compose.foundation

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

class BorderStroke(val width: androidx.compose.ui.unit.Dp, val brush: Color)

fun Modifier.border(border: BorderStroke, shape: androidx.compose.foundation.shape.Shape? = null): Modifier = this
