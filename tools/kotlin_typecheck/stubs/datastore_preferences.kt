package androidx.datastore.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences

fun preferencesDataStore(name: String): androidx.datastore.core.DataStoreFactory<Preferences> =
    androidx.datastore.core.DataStoreFactory()

val Context.stubDataStoreKey: Any get() = this
