package kotlinx.coroutines.channels

/** Minimal stand-ins for the channel API used by callbackFlow. */
class ChannelResult<T> {
    val isSuccess: Boolean get() = true
    val isClosed: Boolean get() = false
}

interface SendChannel<T> {
    fun trySend(element: T): ChannelResult<T>
    fun close(cause: Throwable? = null)
    val isClosedForSend: Boolean
}

interface ProducerScope<T> : SendChannel<T>

/** Real signature: `suspend fun <T> ProducerScope<T>.awaitClose(block: () -> Unit = {})`. */
suspend fun <T> ProducerScope<T>.awaitClose(block: () -> Unit = {}) {}
