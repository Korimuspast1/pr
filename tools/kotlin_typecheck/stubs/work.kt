package androidx.work

import android.content.Context

abstract class ListenableWorker(context: Context, params: WorkerParameters)

abstract class CoroutineWorker(context: Context, params: WorkerParameters) : ListenableWorker(context, params) {
    val applicationContext: Context get() = Context()
    abstract suspend fun doWork(): Result

    class Result private constructor() {
        companion object {
            fun success(): Result = Result()
            fun retry(): Result = Result()
            fun failure(): Result = Result()
        }
    }
}

class WorkerParameters

class Data private constructor() {
    companion object {
        fun Builder(): Builder = Builder()
    }
    class Builder {
        fun putString(key: String, value: String): Builder = this
        fun putInt(key: String, value: Int): Builder = this
        fun build(): Data = Data()
    }
}

class PeriodicWorkRequest

class PeriodicWorkRequestBuilder<T>(period: Long, timeUnit: java.util.concurrent.TimeUnit) {
    fun setInitialDelay(duration: Long, timeUnit: java.util.concurrent.TimeUnit): PeriodicWorkRequestBuilder<T> = this
    fun build(): PeriodicWorkRequest = PeriodicWorkRequest()
}

object ExistingPeriodicWorkPolicy {
    const val UPDATE: String = "update"
    const val KEEP: String = "keep"
}

class WorkManager private constructor() {
    fun enqueueUniquePeriodicWork(name: String, policy: String, request: PeriodicWorkRequest) {}
    fun cancelUniqueWork(name: String) {}
    companion object {
        fun getInstance(context: Context): WorkManager = WorkManager()
    }
}
