package kotlinx.coroutines.flow

import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose

/** callbackFlow / update — the pieces of kotlinx.coroutines.flow used by Numera. */
fun <T> callbackFlow(block: suspend ProducerScope<T>.() -> Unit): Flow<T> = FlowImpl()

inline fun <T> MutableStateFlow<T>.update(function: (T) -> T) {
    value = function(value)
}

fun <T> Flow<T>.onCompletion(action: suspend (cause: Throwable?) -> Unit): Flow<T> = this
