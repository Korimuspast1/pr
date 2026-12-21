package androidx.compose.foundation.shape

import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Re-expose the graphics Shape type under the foundation.shape package name so
// that stub references of the form `androidx.compose.foundation.shape.Shape`
// resolve (in real Compose, Shape lives in androidx.compose.ui.graphics but is
// referenced through both package names).
typealias Shape = androidx.compose.ui.graphics.Shape

class RoundedCornerShape(
    val topStart: Dp = 0.dp,
    val topEnd: Dp = 0.dp,
    val bottomEnd: Dp = 0.dp,
    val bottomStart: Dp = 0.dp,
) : Shape {
    constructor(size: Dp) : this(size, size, size, size)
    constructor(size: Int) : this(Dp(size.toFloat()))
}

object CircleShape : Shape
