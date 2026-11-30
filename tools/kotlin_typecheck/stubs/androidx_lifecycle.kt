package androidx.lifecycle

import android.app.Application
import kotlinx.coroutines.CoroutineScope

open class ViewModel { open fun onCleared() {} }

abstract class AndroidViewModel(application: Application) : ViewModel() {
    private val app: Application = application
    fun <T : Application> getApplication(): T = app as T
}

val ViewModel.viewModelScope: CoroutineScope get() = kotlinx.coroutines.GlobalScope

class Lifecycle {
    enum class Event { ON_CREATE, ON_START, ON_RESUME, ON_PAUSE, ON_STOP, ON_DESTROY, ON_ANY }
    enum class State { CREATED, STARTED, RESUMED, DESTROYED }
    fun addObserver(observer: LifecycleObserver) {}
    fun removeObserver(observer: LifecycleObserver) {}
    val currentState: State get() = State.RESUMED
}

interface LifecycleObserver

fun interface LifecycleEventObserver : LifecycleObserver {
    fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event)
}

interface LifecycleOwner { val lifecycle: Lifecycle }
