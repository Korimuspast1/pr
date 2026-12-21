package com.google.common.util.concurrent

open class ListenableFuture<T> {
    open fun addListener(listener: Runnable, executor: java.util.concurrent.Executor) {}
    open fun get(): T = throw UnsupportedOperationException()
    open fun get(timeout: Long, unit: java.util.concurrent.TimeUnit): T = throw UnsupportedOperationException()
}
