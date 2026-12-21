package androidx.compose.runtime

/**
 * Real `@Composable` targets TYPE as well as FUNCTION/PROPERTY — that is how
 * `@Composable () -> Unit` parameter types are written. Omitting TYPE produces
 * a flood of bogus errors in every screen file.
 */
@Target(
    AnnotationTarget.FUNCTION,
    AnnotationTarget.TYPE,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.PROPERTY_GETTER,
    AnnotationTarget.VALUE_PARAMETER,
    AnnotationTarget.TYPE_PARAMETER,
    AnnotationTarget.LOCAL_VARIABLE,
    AnnotationTarget.FILE,
    AnnotationTarget.CLASS,
)
annotation class Composable

annotation class DisallowComposableCalls

interface State<out T> {
    val value: T
}
interface MutableState<T> : State<T> {
    override var value: T
}
class MutableStateImpl<T>(override var value: T) : MutableState<T>

operator fun <T> State<T>.getValue(thisObj: Any?, property: kotlin.reflect.KProperty<*>): T = value
operator fun <T> MutableState<T>.setValue(thisObj: Any?, property: kotlin.reflect.KProperty<*>, v: T) { value = v }

fun <T> mutableStateOf(value: T): MutableState<T> = MutableStateImpl(value)

fun <T> remember(calculation: () -> T): T = calculation()
fun <T> remember(key1: Any?, calculation: () -> T): T = calculation()
fun <T> remember(key1: Any?, key2: Any?, calculation: () -> T): T = calculation()
fun <T> remember(vararg keys: Any?, calculation: () -> T): T = calculation()

fun <T> mutableStateListOf(): MutableList<T> = ArrayList()
fun <T> mutableStateListOf(vararg elements: T): MutableList<T> = ArrayList()

// Flow -> Compose state (mirrors androidx.compose.runtime.collectAsState)
fun <T> kotlinx.coroutines.flow.Flow<T>.collectAsState(initial: T): State<T> = mutableStateOf(initial)
fun <T> kotlinx.coroutines.flow.Flow<T>.collectAsState(): State<T> = mutableStateOf(null as T)
fun <T> kotlinx.coroutines.flow.StateFlow<T>.collectAsState(): State<T> = mutableStateOf(this.value)

// produceState (mirrors androidx.compose.runtime.produceState)
interface MutableStateScope<T> {
    var value: T
}
fun <T> produceState(initialValue: T, vararg keys: Any?, producer: suspend MutableStateScope<T>.() -> Unit): State<T> = mutableStateOf(initialValue)
fun <T> produceState(initialValue: T, producer: suspend MutableStateScope<T>.() -> Unit): State<T> = mutableStateOf(initialValue)

class DisposableEffectScope {
    fun onDispose(onDisposeEffect: () -> Unit): DisposableEffectResult = DisposableEffectResult()
}

class CompositionLocal<T> { val current: T get() = throw UnsupportedOperationException() }
interface CompositionLocalProvider
class DisposableEffectResult

@Composable fun DisposableEffect(key1: Any?, effect: DisposableEffectScope.() -> DisposableEffectResult) {}
@Composable fun DisposableEffect(key1: Any?, key2: Any?, effect: DisposableEffectScope.() -> DisposableEffectResult) {}
@Composable fun LaunchedEffect(key1: Any?, block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {}
@Composable fun LaunchedEffect(key1: Any?, key2: Any?, block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {}
@Composable fun rememberCoroutineScope(): kotlinx.coroutines.CoroutineScope = kotlinx.coroutines.GlobalScope
@Composable fun SideEffect(effect: () -> Unit) {}
