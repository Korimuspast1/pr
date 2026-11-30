package kotlinx.coroutines.tasks

import com.google.android.gms.tasks.Task

/** kotlinx-coroutines-play-services */
suspend fun <T> Task<T>.await(): T = throw UnsupportedOperationException()
