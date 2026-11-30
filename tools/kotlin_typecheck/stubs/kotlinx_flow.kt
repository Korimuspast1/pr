package kotlinx.coroutines.flow

interface FlowCollector<T> { suspend fun emit(value: T) }
interface Flow<T> { suspend fun collect(collector: suspend (T) -> Unit) }
interface StateFlow<T> : Flow<T> { val value: T }
interface MutableStateFlow<T> : StateFlow<T> { override var value: T }

class MutableStateFlowImpl<T>(override var value: T) : MutableStateFlow<T> {
    override suspend fun collect(collector: suspend (T) -> Unit) {}
}

fun <T> MutableStateFlow(value: T): MutableStateFlow<T> = MutableStateFlowImpl(value)

class StateFlowImpl<T>(override val value: T) : StateFlow<T> {
    override suspend fun collect(collector: suspend (T) -> Unit) {}
}

fun <T> MutableStateFlow<T>.asStateFlow(): StateFlow<T> = StateFlowImpl(value)

class FlowImpl<T> : Flow<T> { override suspend fun collect(collector: suspend (T) -> Unit) {} }
fun <T> flowImpl(): Flow<T> = FlowImpl()

class SharingStarted {
    companion object {
        @JvmStatic val Eagerly: SharingStarted = SharingStarted()
        @JvmStatic val Lazily: SharingStarted = SharingStarted()
        @JvmStatic fun WhileSubscribed(stopTimeoutMillis: Long = 0): SharingStarted = SharingStarted()
    }
}

fun <T, R> Flow<T>.map(transform: suspend (T) -> R): Flow<R> = flowImpl()
fun <T> Flow<T>.filter(predicate: (T) -> Boolean): Flow<T> = this
fun <T> Flow<T>.onEach(action: (T) -> Unit): Flow<T> = this
fun <T> Flow<T>.catch(action: (Throwable) -> Unit): Flow<T> = this
fun <T> Flow<T>.flowOn(context: kotlin.coroutines.CoroutineContext): Flow<T> = this
fun <T> Flow<T>.stateIn(scope: kotlinx.coroutines.CoroutineScope, started: SharingStarted, initialValue: T): StateFlow<T> = StateFlowImpl(initialValue)

fun <T1, T2, R> combine(flow: Flow<T1>, flow2: Flow<T2>, transform: (T1, T2) -> R): Flow<R> = flowImpl()
fun <T1, T2, T3, R> combine(flow: Flow<T1>, flow2: Flow<T2>, flow3: Flow<T3>, transform: (T1, T2, T3) -> R): Flow<R> = flowImpl()
fun <T1, T2, T3, T4, R> combine(flow: Flow<T1>, flow2: Flow<T2>, flow3: Flow<T3>, flow4: Flow<T4>, transform: (T1, T2, T3, T4) -> R): Flow<R> = flowImpl()
fun <T1, T2, T3, T4, T5, R> combine(
    flow: Flow<T1>,
    flow2: Flow<T2>,
    flow3: Flow<T3>,
    flow4: Flow<T4>,
    flow5: Flow<T5>,
    transform: (T1, T2, T3, T4, T5) -> R,
): Flow<R> = flowImpl()
