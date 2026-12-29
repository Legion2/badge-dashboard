package io.github.legion2.badge_dashboard.data

import io.github.legion2.badge_dashboard.ai.RunRecord
import io.github.legion2.badge_dashboard.ai.bounded
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * What the assistant did to one program.
 *
 * @property runs the last runs, oldest first, with every step and why each ended
 * @property undo the program texts from before the last runs, oldest first, so that each run can be taken back
 */
@Serializable
data class AssistantHistory(
    val runs: List<RunRecord> = emptyList(),
    val undo: List<String> = emptyList(),
)

private const val runsConfigKey = "program_runs"
private const val MAX_RUNS = 5
private const val MAX_UNDO = 5
private const val MAX_CHARACTERS = 60_000

/**
 * Keeps the runs of the assistant next to the programs, so that a run that went wrong can be looked at
 * later. It is kept apart from the programs themselves, which stay readable for earlier versions of the
 * app, and it never holds the API key.
 */
class RunStore : KoinComponent {
    private val config: PersistentConfig by inject()
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private fun all(): Map<String, AssistantHistory> =
        try {
            config.getConfig(runsConfigKey)?.let { json.decodeFromString<Map<String, AssistantHistory>>(it) }.orEmpty()
        } catch (_: SerializationException) {
            emptyMap()
        } catch (_: IllegalArgumentException) {
            emptyMap()
        }

    fun history(programId: String): AssistantHistory = all()[programId] ?: AssistantHistory()

    /** Keeps [history] for the program, cut down to the last runs and to a size that stays small. */
    suspend fun keep(
        programId: String,
        history: AssistantHistory,
    ) {
        var bounded = AssistantHistory(history.runs.takeLast(MAX_RUNS).map { it.bounded() }, history.undo.takeLast(MAX_UNDO))
        while (bounded.runs.size > 1 && json.encodeToString(bounded).length > MAX_CHARACTERS) bounded = bounded.copy(runs = bounded.runs.drop(1))
        mutex.withLock {
            val kept = all() + (programId to bounded)
            config.setConfig(runsConfigKey, json.encodeToString(kept.filterValues { it.runs.isNotEmpty() || it.undo.isNotEmpty() }))
        }
    }

    /** Forgets the runs of programs that no longer exist. */
    suspend fun forgetAllBut(programIds: Set<String>) {
        mutex.withLock {
            val all = all()
            val kept = all.filterKeys { it in programIds }
            if (kept.size != all.size) config.setConfig(runsConfigKey, json.encodeToString(kept))
        }
    }
}
