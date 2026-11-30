package kotlinx.coroutines

import kotlin.coroutines.CoroutineContext

/** `CoroutineDispatcher` is a `CoroutineContext.Element`; `limitedParallelism` is a *member*. */
abstract class CoroutineDispatcher : CoroutineContext.Element {
    final override val key: CoroutineContext.Key<*> = Key
    abstract fun limitedParallelism(parallelism: Int): CoroutineDispatcher

    companion object Key : CoroutineContext.Key<CoroutineDispatcher>
}

class DispatchersImpl : CoroutineDispatcher() {
    override fun limitedParallelism(parallelism: Int): CoroutineDispatcher = this
}

object Dispatchers {
    @JvmStatic val Default: CoroutineDispatcher = DispatchersImpl()
    @JvmStatic val IO: CoroutineDispatcher = DispatchersImpl()
    @JvmStatic val Main: CoroutineDispatcher = DispatchersImpl()
    @JvmStatic val Unconfined: CoroutineDispatcher = DispatchersImpl()
}

interface CoroutineScope { val coroutineContext: CoroutineContext }
object ScopeImpl : CoroutineScope {
    override val coroutineContext: CoroutineContext get() = kotlin.coroutines.EmptyCoroutineContext
}

object GlobalScope : CoroutineScope {
    override val coroutineContext: CoroutineContext get() = kotlin.coroutines.EmptyCoroutineContext
}

class Job {
    val isActive: Boolean get() = true
    fun cancel() {}
    fun join() {}
}

suspend fun delay(timeMillis: Long) {}
fun CoroutineScope.launch(block: suspend CoroutineScope.() -> Unit): Job = Job()
fun CoroutineScope.launch(context: CoroutineContext, block: suspend CoroutineScope.() -> Unit): Job = Job()
suspend fun <T> withContext(context: CoroutineContext, block: suspend CoroutineScope.() -> T): T = block(ScopeImpl)
fun coroutineScope(block: suspend CoroutineScope.() -> Unit) {}
val CoroutineScope.isActive: Boolean get() = true

fun <T> runBlocking(block: suspend CoroutineScope.() -> T): T = throw UnsupportedOperationException()
