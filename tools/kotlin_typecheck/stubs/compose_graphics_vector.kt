package androidx.compose.ui.graphics.vector

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.Dp

/** Signature-only stand-ins for the ImageVector builder DSL. */
open class ImageVector {
    open val name: String get() = ""

    class Builder(
        val name: String = "",
        val defaultWidth: Dp = Dp(24f),
        val defaultHeight: Dp = Dp(24f),
        val viewportWidth: Float = 24f,
        val viewportHeight: Float = 24f,
    ) {
        fun addPath(
            pathData: List<PathNode> = emptyList(),
            pathFillType: PathFillType = PathFillType.NonZero,
            name: String = "",
            fill: Brush? = null,
        ): Builder = this

        fun build(): ImageVector = ImageVector()
    }
}

sealed class PathNode
enum class PathFillType { NonZero, EvenOdd }

class PathParser {
    fun parsePathString(pathData: String): PathParser = this
    fun toNodes(): List<PathNode> = emptyList()
}
