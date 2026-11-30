package androidx.datastore.preferences.core

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow


class Preferences {
    operator fun <T> get(key: PreferencesKey<T>): T? = null
}

suspend fun DataStore<Preferences>.edit(transform: suspend (MutablePreferences) -> Unit): Preferences =
    throw UnsupportedOperationException()

class MutablePreferences {
    operator fun <T> set(key: PreferencesKey<T>, value: T) {}
}

class PreferencesKey<T>(val name: String)

fun booleanPreferencesKey(name: String): PreferencesKey<Boolean> = PreferencesKey(name)
fun intPreferencesKey(name: String): PreferencesKey<Int> = PreferencesKey(name)
fun stringPreferencesKey(name: String): PreferencesKey<String> = PreferencesKey(name)
fun longPreferencesKey(name: String): PreferencesKey<Long> = PreferencesKey(name)
