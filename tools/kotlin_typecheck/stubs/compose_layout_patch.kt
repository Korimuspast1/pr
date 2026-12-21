package androidx.compose.foundation.layout

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

interface BoxScope {
    fun Modifier.align(alignment: Alignment): Modifier = this
    fun Modifier.matchParentSize(): Modifier = this
}
interface RowScope {
    fun Modifier.align(vertical: Alignment): Modifier = this
    fun Modifier.weight(weight: Float, fill: Boolean = true): Modifier = this
}
interface ColumnScope {
    fun Modifier.align(horizontal: Alignment): Modifier = this
    fun Modifier.weight(weight: Float, fill: Boolean = true): Modifier = this
    fun Modifier.matchParentSize(): Modifier = this
}

// Arrangement extras
fun Arrangement.Companion.spacedBy(space: androidx.compose.ui.unit.Dp): Arrangement = Arrangement()
