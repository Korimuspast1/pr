package com.google.android.gms.tasks

/** Minimal stand-in for play-services Task; `await()` lives in kotlinx-coroutines-play-services. */
open class Task<T> {
    fun getResult(): T = throw UnsupportedOperationException()
    fun isComplete(): Boolean = false
    fun isSuccessful(): Boolean = false
    fun isCanceled(): Boolean = false
    fun getException(): Exception? = null
    fun addOnSuccessListener(listener: (T) -> Unit): Task<T> = this
    fun addOnFailureListener(listener: (Exception) -> Unit): Task<T> = this
    fun addOnCompleteListener(listener: (Task<T>) -> Unit): Task<T> = this
}
