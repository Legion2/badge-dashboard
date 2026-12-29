package io.github.legion2.badge_dashboard.ai

import ai.koog.http.client.ktor.KtorKoogHttpClient
import ai.koog.prompt.executor.clients.LLMClientAPI
import ai.koog.prompt.executor.clients.openrouter.OpenRouterLLMClient
import io.github.legion2.badge_dashboard.data.AssistantHistory
import io.github.legion2.badge_dashboard.data.PersistentConfig
import io.github.legion2.badge_dashboard.data.ProgramLibrary
import io.github.legion2.badge_dashboard.data.RunStore
import io.github.legion2.badge_dashboard.data.SecretStore
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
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
     * Writes or changes a program as [turn] asks, starting from [source]. Only the request, the program
     * text and its test results are sent, and nothing that identifies the user or the app.
     *
     * @param nudge asked before every step: what the user said meanwhile, or null
     */
    suspend fun run(
        turn: Turn,
        source: String,
        nudge: () -> String? = { null },
        onEvent: (AgentEvent) -> Unit,
    ): AgentOutcome =
        withContext(Dispatchers.Default) {
            val key = secrets.get(KEY_NAME)
            if (key == null) {
                val message = "Add an OpenRouter API key in the settings first."
                onEvent(AgentEvent.Entry(TimelineEntry.Request(turn.kind, turn.text)))
                onEvent(AgentEvent.Entry(TimelineEntry.Ended(AgentEnd.FAILED, message, false)))
                return@withContext AgentOutcome(AgentEnd.FAILED, source, false, message, 0, 0, 0)
            }
            val client = connect(key)
            try {
                ProgramAgent(client, openRouterModel(modelId())).run(turn, source, nudge, onEvent)
            } finally {
                client.close()
            }
        }

    /** The model that is asked, as the user set it. */
    fun modelId(): String = config.getConfig(modelConfigKey)?.takeIf(String::isNotBlank) ?: DEFAULT_MODEL

    private val sessions = HashMap<String, AssistantSession>()

    /** The conversation about the program [programId]. It goes on when the editor is left, and is the same one when it is opened again. */
    fun session(programId: String): AssistantSession = sessions.getOrPut(programId) { AssistantSession(programId, this, library, runs, coroutineScope) }

    /**
     * Lets go of the conversations of programs that no longer exist. The programs keep their history in
     * the [RunStore] alone, so the map would otherwise hold a session for every program ever opened. A
     * session the editor still shows goes on working, and a run under way still ends and keeps its draft.
     */
    suspend fun forgetMissingPrograms() {
        val existing = library.all.first().map { it.id }.toSet()
        sessions.keys.retainAll(existing)
    }

    private val library: ProgramLibrary by inject()
    private val runs: RunStore by inject()
}

/**
 * What the conversation about a program looks like right now.
 *
 * @property runs the runs that are over, oldest first
 * @property current the steps of the run that is under way
 * @property activity what the model is busy with at this moment
 * @property queued what the user said during the run and the model has not been told yet
 * @property undo the program texts from before the last runs, oldest first
 */
data class SessionState(
    val runs: List<RunRecord> = emptyList(),
    val current: List<TimelineEntry> = emptyList(),
    val running: Boolean = false,
    val activity: Activity? = null,
    val usage: AgentEvent.Usage? = null,
    val queued: List<String> = emptyList(),
    val undo: List<String> = emptyList(),
) {
    /** Everything that happened, the runs one after the other. */
    val entries: List<TimelineEntry> get() = runs.flatMap { it.entries } + current

    /** What was asked for first, which a retry starts over with. */
    val firstRequest: String?
        get() = entries.filterIsInstance<TimelineEntry.Request>().lastOrNull { it.kind == TurnKind.REQUEST || it.kind == TurnKind.RETRY }?.text
}

/**
 * The conversation with the assistant about one program: what was asked, what the model did, and the
 * versions from before each run. A run changes the program in the library and nothing else. It never
 * sends anything to a badge.
 */
class AssistantSession internal constructor(
    private val programId: String,
    private val assistant: ProgramAssistant,
    private val library: ProgramLibrary,
    private val store: RunStore,
    private val scope: CoroutineScope,
) {
    private val mutable = MutableStateFlow(store.history(programId).let { SessionState(runs = it.runs, undo = it.undo) })
    val state: StateFlow<SessionState> = mutable

    private val draftsOut = MutableSharedFlow<String>(extraBufferCapacity = 64)

    /** The program text whenever the assistant or an undo changed it, for an editor that is open. */
    val drafts: SharedFlow<String> = draftsOut

    private var job: Job? = null

    private suspend fun write(source: String) {
        library.setSource(programId, source)
        draftsOut.emit(source)
    }

    private suspend fun keep() = mutable.value.let { store.keep(programId, AssistantHistory(it.runs, it.undo)) }

    private fun history(): List<PastTurn> =
        mutable.value.runs.mapNotNull { run ->
            val asked = run.entries.filterIsInstance<TimelineEntry.Request>().joinToString(" ") { it.text }
            val answer = run.entries.filterIsInstance<TimelineEntry.Ended>().lastOrNull()?.message
            if (asked.isEmpty() || answer == null) null else PastTurn(asked, answer)
        }

    /**
     * Starts a run, or, while one is under way, queues [text] for the model's next step.
     *
     * @param source the program as it is in the editor, with what the user typed
     */
    fun send(
        kind: TurnKind,
        text: String,
        source: String,
    ) {
        if (mutable.value.running) {
            mutable.update { it.copy(queued = it.queued + text) }
            return
        }
        val model = assistant.modelId()
        // A retry forgets what was said before, so the conversation it starts is a new one
        val turn = Turn(kind, text, if (kind == TurnKind.RETRY) emptyList() else history())
        mutable.update { it.copy(running = true, current = emptyList(), usage = null, activity = null, queued = emptyList(), undo = (it.undo + source).takeLast(5)) }
        job =
            scope.launch {
                var finished = false
                var latest: String? = null
                // Drafts are written in the order they came, one at a time
                val writes = Channel<String>(Channel.UNLIMITED)
                val writer = launch { for (draft in writes) write(draft) }
                try {
                    val outcome =
                        assistant.run(
                            turn,
                            source,
                            nudge = {
                                var taken: String? = null
                                mutable.update { state ->
                                    taken = state.queued.firstOrNull()
                                    state.copy(queued = state.queued.drop(1))
                                }
                                taken
                            },
                        ) { event ->
                            when (event) {
                                is AgentEvent.Entry -> mutable.update { it.copy(current = it.current + event.entry) }
                                is AgentEvent.Live -> mutable.update { it.copy(activity = event.activity) }
                                is AgentEvent.Usage -> mutable.update { it.copy(usage = event) }
                                is AgentEvent.Draft -> {
                                    latest = event.evaluation.source
                                    writes.trySend(event.evaluation.source)
                                }
                            }
                        }
                    writes.send(outcome.source)
                    writes.close()
                    writer.join()
                    finished = true
                    // A run that changed nothing leaves nothing to take back
                    if (!outcome.changed) mutable.update { it.copy(undo = it.undo.dropLast(1)) }
                } finally {
                    withContext(NonCancellable) {
                        // A run that was stopped leaves the program as far as the model got
                        if (!finished) latest?.let { write(it) }
                        mutable.update {
                            val entries =
                                if (finished) it.current else it.current + TimelineEntry.Ended(AgentEnd.STOPPED, "Stopped. The program is as far as the model got.", false)
                            it.copy(runs = (it.runs + RunRecord(model, entries)).takeLast(5), current = emptyList(), running = false, activity = null, queued = emptyList())
                        }
                        keep()
                    }
                }
            }
    }

    /** Ends the run that is under way. The program stays as far as the model got. */
    fun stop() {
        job?.cancel()
    }

    /** Takes what was queued for the model back, for example to change the words. */
    fun unqueue() = mutable.update { it.copy(queued = emptyList()) }

    /** Puts the program back to what it was before the last run that changed it. */
    fun undo() {
        if (mutable.value.running) return
        val previous = mutable.value.undo.lastOrNull() ?: return
        mutable.update { it.copy(undo = it.undo.dropLast(1)) }
        scope.launch {
            write(previous)
            keep()
        }
    }

    /** Forgets the conversation. The program and the versions to go back to stay. */
    fun forget() {
        if (mutable.value.running) return
        mutable.update { it.copy(runs = emptyList(), usage = null) }
        scope.launch { keep() }
    }
}
