package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Keeps the configuration as a JSON object in [file].
 */
class FilePersistentConfig(private val file: File) : PersistentConfig {
    private val values = MutableStateFlow(load())

    private fun load(): Map<String, String> =
        file.takeIf { it.exists() }?.let { Json.decodeFromString<Map<String, String>>(it.readText()) }.orEmpty()

    private fun store(change: (Map<String, String>) -> Map<String, String>) {
        val updated = values.updateAndGet(change)
        file.parentFile?.mkdirs()
        file.writeText(Json.encodeToString(updated))
    }

    override suspend fun setConfig(key: String, value: String) = store { it + (key to value) }

    override fun getConfig(key: String): String? = values.value[key]

    override fun getConfigAsFlow(key: String): Flow<String?> = values.map { it[key] }.distinctUntilChanged()

    override suspend fun unsetConfig(key: String) = store { it - key }

    override suspend fun reset() = store { emptyMap() }
}
