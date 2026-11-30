package androidx.datastore.core

import kotlinx.coroutines.flow.Flow

class DataStore<T> {
    val data: Flow<T> get() = throw UnsupportedOperationException()
}
