package io.github.legion2.badge_dashboard.ai

import ai.koog.http.client.ktor.KtorKoogHttpClient
import ai.koog.prompt.executor.clients.LLMClientAPI
import ai.koog.prompt.executor.clients.openrouter.OpenRouterLLMClient
import io.github.legion2.badge_dashboard.data.PersistentConfig
import io.github.legion2.badge_dashboard.data.SecretStore
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private const val modelConfigKey = "ai_model"
private const val KEY_NAME = "openrouter"

/**
 * Writes programs with a model reached through OpenRouter, using the key the user entered.
 * Without a key everything else in the app works as before.
 */
class ProgramAssistant(
    /** Reaches the model with the user's key. Replaced in tests. */
    private val connect: (key: String) -> LLMClientAPI = { key ->
        OpenRouterLLMClient(apiKey = key, httpClientFactory = KtorKoogHttpClient.Factory(HttpClient()))
    },
) : KoinComponent {
    private val config: PersistentConfig by inject()
    private val secrets: SecretStore by inject()
    private val coroutineScope: CoroutineScope by inject()

    val model: Flow<String> = config.getConfigAsFlow(modelConfigKey).map { it?.takeIf(String::isNotBlank) ?: DEFAULT_MODEL }

    private val keyPresent = MutableStateFlow(false)

    /** True once a key is stored. The key itself is never handed out. */
    val hasKey: StateFlow<Boolean> = keyPresent

    /** How the key is kept on this device, for telling the user. */
    val keyProtection: String get() = secrets.protection

    init {
        coroutineScope.launch(Dispatchers.Default) { keyPresent.value = secrets.get(KEY_NAME) != null }
    }

    /** Stores the key, or forgets it if [key] is blank. */
    suspend fun setKey(key: String) {
        withContext(Dispatchers.Default) { secrets.set(KEY_NAME, key) }
        keyPresent.value = key.isNotBlank()
    }

    suspend fun setModel(id: String) {
        if (id.isBlank() || id.trim() == DEFAULT_MODEL) config.unsetConfig(modelConfigKey) else config.setConfig(modelConfigKey, id.trim())
    }

    /**
     * Writes or changes a program as [request] asks, starting from [source]. Only the request, the program
     * text and its test results are sent, and nothing that identifies the user or the app.
     */
    suspend fun generate(
        request: String,
        source: String,
        onEvent: (AgentEvent) -> Unit,
    ): AgentOutcome =
        withContext(Dispatchers.Default) {
            val key = secrets.get(KEY_NAME) ?: return@withContext AgentOutcome(AgentEnd.FAILED, source, false, "Add an OpenRouter API key in the settings first.", 0, 0, 0)
            val modelId = config.getConfig(modelConfigKey)?.takeIf(String::isNotBlank) ?: DEFAULT_MODEL
            val client = connect(key)
            try {
                ProgramAgent(client, openRouterModel(modelId)).run(request, source, onEvent)
            } finally {
                client.close()
            }
        }
}
