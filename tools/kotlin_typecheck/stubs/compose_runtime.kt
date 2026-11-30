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

interface State<out T> { val value: T }
interface MutableState<T> : State<T> { override var value: T }
class MutableStateImpl<T>(override var value: T) : MutableState<T>

fun <T> mutableStateOf(value: T): MutableState<T> = MutableStateImpl(value)

operator fun <T> State<T>.getValue(thisObj: Any?, property: kotlin.reflect.KProperty<*>): T = value
operator fun <T> MutableState<T>.setValue(thisObj: Any?, property: kotlin.reflect.KProperty<*>, v: T) { value = v }

fun <T> remember(calculation: () -> T): T = calculation()
fun <T> remember(key1: Any?, calculation: () -> T): T = calculation()
fun <T> remember(key1: Any?, key2: Any?, calculation: () -> T): T = calculation()
fun <T> remember(vararg keys: Any?, calculation: () -> T): T = calculation()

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
