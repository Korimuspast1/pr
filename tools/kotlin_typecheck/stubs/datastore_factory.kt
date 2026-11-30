package androidx.datastore.core

class DataStoreFactory<T> {
    operator fun provideDelegate(thisRef: Any?, property: kotlin.reflect.KProperty<*>): Lazy<DataStore<T>> =
        lazyOf(DataStore())
}
