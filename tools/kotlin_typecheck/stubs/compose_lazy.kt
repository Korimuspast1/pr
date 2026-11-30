package androidx.compose.foundation.lazy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

interface LazyListScope {
    fun item(
        key: Any? = null,
        contentType: Any? = null,
        content: @Composable () -> Unit,
    ) {}

    fun <T> items(
        items: List<T>,
        key: ((T) -> Any)? = null,
        contentType: ((T) -> Any?)? = null,
        itemContent: @Composable (T) -> Unit,
    ) {}
}

@Composable
fun LazyColumn(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    verticalArrangement: Arrangement = Arrangement(),
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: LazyListScope.() -> Unit,
) {}

fun LazyListScope.item(content: @Composable () -> Unit) {}
fun <T> LazyListScope.items(items: List<T>, itemContent: @Composable (T) -> Unit) {}
