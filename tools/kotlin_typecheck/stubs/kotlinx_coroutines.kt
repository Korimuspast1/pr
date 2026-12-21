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

// ---- extras used by the VPN module's offline type-check ----
operator fun CoroutineContext.plus(other: CoroutineContext): CoroutineContext = other
fun CoroutineScope(context: CoroutineContext): CoroutineScope = ScopeImpl
fun SupervisorJob(parent: kotlin.coroutines.CoroutineContext? = null): Job = Job()

class Deferred<T> {
    suspend fun await(): T = TODO()
}
fun <T> CoroutineScope.async(block: suspend CoroutineScope.() -> T): Deferred<T> = Deferred()
fun <T> CoroutineScope.async(context: CoroutineContext, block: suspend CoroutineScope.() -> T): Deferred<T> = Deferred()
fun <T> Collection<Deferred<T>>.awaitAll(): List<T> = emptyList()
