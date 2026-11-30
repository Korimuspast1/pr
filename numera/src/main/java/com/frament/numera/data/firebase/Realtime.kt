package com.frament.numera.data.firebase

/**
 * One emission of a realtime Firestore subscription.
 *
 * @param value     last known documents (null until the first server answer).
 * @param fromCache true when the data came from the local cache (offline or not yet synced).
 * @param error     listener failure, delivered *without* closing the stream so the UI can keep
 *                  showing cached data and retry later.
 */
data class Realtime<T>(
    val value: T?,
    val fromCache: Boolean = false,
    val error: Throwable? = null,
)
