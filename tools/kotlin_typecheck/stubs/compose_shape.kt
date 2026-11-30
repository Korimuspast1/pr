package androidx.compose.foundation.shape

import androidx.compose.ui.unit.Dp

abstract class Shape

class RoundedCornerShape(val topStart: Dp, val topEnd: Dp, val bottomEnd: Dp, val bottomStart: Dp) : Shape() {
    constructor(size: Dp) : this(size, size, size, size)
    constructor(size: Int) : this(Dp(size.toFloat()))
}

object CircleShape : Shape()
