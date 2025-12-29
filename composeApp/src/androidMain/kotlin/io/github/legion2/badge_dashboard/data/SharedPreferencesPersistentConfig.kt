package io.github.legion2.badge_dashboard.data

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*

class SharedPreferencesPersistentConfig(private val sharedPreferences: SharedPreferences) : PersistentConfig {
    override suspend fun setConfig(key: String, value: String) {
        sharedPreferences.edit { putString(key, value) }
    }

    override fun getConfig(key: String): String? {
        return sharedPreferences.getString(key, null)
    }

    private fun getChanges(key: String): Flow<String?> {
        return callbackFlow {
            // key can be null when preferences are cleared on Android R+
            val listener =
                SharedPreferences.OnSharedPreferenceChangeListener { _, key: String? -> trySend(key) }
            sharedPreferences.registerOnSharedPreferenceChangeListener(listener)
            awaitClose { sharedPreferences.unregisterOnSharedPreferenceChangeListener(listener) }
        }.filter { it == key || it == null }
    }

    override fun getConfigAsFlow(key: String): Flow<String?> {
        return getChanges(key).onStart { emit("trigger first load") }
            .map { getConfig(key) }.conflate().distinctUntilChanged()
    }

    override suspend fun unsetConfig(key: String) {
        sharedPreferences.edit { remove(key) }
    }

    override suspend fun reset() {
        sharedPreferences.edit { clear() }
    }
}
