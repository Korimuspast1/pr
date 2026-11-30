package androidx.compose.foundation.layout

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/* Scopes + Arrangement overloads + layout modifiers. */

fun Modifier.imePadding(): Modifier = this
fun Modifier.systemBarsPadding(): Modifier = this
fun Modifier.safeDrawingPadding(): Modifier = this

interface ColumnScope {
    fun Modifier.weight(weight: Float, fill: Boolean = true): Modifier
    fun Modifier.align(alignment: Alignment.Horizontal): Modifier
}

interface RowScope {
    fun Modifier.weight(weight: Float, fill: Boolean = true): Modifier
    fun Modifier.align(alignment: Alignment.Vertical): Modifier
}

interface BoxScope {
    fun Modifier.align(alignment: Alignment): Modifier
}

/* Arrangement overloads with alignment (used by ListingDetailScreen). */
fun Arrangement.Companion.spacedBy(space: Dp, alignment: Alignment.Vertical): Arrangement = Arrangement()
fun Arrangement.Companion.spacedBy(space: Dp, alignment: Alignment.Horizontal): Arrangement = Arrangement()
