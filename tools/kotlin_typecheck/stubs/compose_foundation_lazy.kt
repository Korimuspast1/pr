package androidx.compose.foundation.lazy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class LazyListScope
class LazyItemScope
class LazyListState {
    suspend fun animateScrollToItem(index: Int, scrollOffset: Int = 0) {}
    suspend fun scrollToItem(index: Int, scrollOffset: Int = 0) {}
}

@Composable
fun rememberLazyListState(firstVisibleItemIndex: Int = 0, firstVisibleItemScrollOffset: Int = 0): LazyListState = LazyListState()

@Composable
fun LazyColumn(
    modifier: Modifier = Modifier.INSTANCE,
    state: LazyListState = LazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    reverseLayout: Boolean = false,
    verticalArrangement: Arrangement = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) {}

@Composable
fun LazyRow(
    modifier: Modifier = Modifier.INSTANCE,
    state: LazyListState = LazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalArrangement: Arrangement = Arrangement.Start,
    content: LazyListScope.() -> Unit,
) {}

fun <T> LazyListScope.items(
    items: List<T>,
    key: ((T) -> Any)? = null,
    itemContent: @Composable LazyItemScope.(T) -> Unit,
) {}

fun <T> LazyListScope.itemsIndexed(
    items: List<T>,
    key: ((Int, T) -> Any)? = null,
    itemContent: @Composable LazyItemScope.(Int, T) -> Unit,
) {}

fun LazyListScope.item(content: @Composable LazyItemScope.() -> Unit) {}
fun LazyListScope.item(key: Any? = null, content: @Composable LazyItemScope.() -> Unit) {}
