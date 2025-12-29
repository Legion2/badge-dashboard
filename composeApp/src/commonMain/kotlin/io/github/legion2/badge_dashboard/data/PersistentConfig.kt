package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.flow.Flow

/**
 * Persistent configuration storage.
 */
interface PersistentConfig {
    suspend fun setConfig(key: String, value: String)

    fun getConfig(key: String): String?

    fun getConfigAsFlow(key: String): Flow<String?>

    suspend fun unsetConfig(key: String)

    /**
     * Delete all persistent configuration values.
     */
    suspend fun reset()
}

