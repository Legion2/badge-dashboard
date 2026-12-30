package io.github.legion2.badge_dashboard.ai

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import ai.koog.http.client.KoogHttpClientException
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.clients.LLMClientAPI
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.streaming.StreamFrame
import io.github.legion2.badge_dashboard.wasm.isStarterProgram
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

const val DEFAULT_MODEL = "deepseek/deepseek-v4.1-flash-1214"

/** How far the agent may go before it has to stop with what it has. */
data class AgentLimits(
    /** Requests to the model. */
    val steps: Int = 14,
    /** Tokens sent and received, added up over all requests. */
    val tokens: Int = 250_000,
    val time: Duration = 4.minutes,
    /** How often the same failure may come back in a row before the agent counts as stuck. */
    val sameFailure: Int = 4,
)

/** What the model is busy with right now, before the step it belongs to is complete. */
data class Activity(
    val kind: Kind,
    /** The end of the text that has arrived so far. */
    val text: String = "",
    /** How many characters have arrived so far. */
    val characters: Int = 0,
) {
    enum class Kind { WAITING, THINKING, ANSWERING, WRITING }
}

/** What the agent is doing, for showing it to the user. */
sealed interface AgentEvent {
    /** One more thing that happened, complete. */
    data class Entry(
        val entry: TimelineEntry,
    ) : AgentEvent

    /** What is under way, or null when nothing is. */
    data class Live(
        val activity: Activity?,
    ) : AgentEvent

    /** The program changed. [evaluation] says what the badge would make of it. */
    data class Draft(
        val evaluation: Evaluation,
    ) : AgentEvent

    data class Usage(
        val steps: Int,
        val inputTokens: Int,
        val outputTokens: Int,
    ) : AgentEvent
}

/** What the user asked before, and what the model answered in the end. */
data class PastTurn(
    val request: String,
    val answer: String,
)

/**
 * What a run is to do.
 *
 * @property text the user's words, or for [TurnKind.FIX] the problem to fix
 * @property history the earlier turns of this conversation, oldest first; only the last few are passed on
 */
class Turn(
    val kind: TurnKind,
    val text: String,
    val history: List<PastTurn> = emptyList(),
)

/**
 * Where the agent ended.
 *
 * @property source the program it leaves: the latest draft if that works, otherwise the last draft of this run
 * that worked, otherwise the latest draft. The program from before the run only if the run changed nothing.
 * @property passed true if [source] compiles and runs on the simulated badge
 * @property message what to tell the user: the model's own words when it finished, otherwise what is still wrong
 * @property changed true if the run changed the program
 */
class AgentOutcome(
    val end: AgentEnd,
    val source: String,
    val passed: Boolean,
    val message: String,
    val steps: Int,
    val inputTokens: Int,
    val outputTokens: Int,
    val changed: Boolean = false,
)

private const val WRITE = "write_program"
private const val EDIT = "edit_program"
private const val READ = "read_program"

private val TOOLS =
    listOf(
        ToolDescriptor(
            name = WRITE,
            description =
                "Replaces the whole program with new WAT source, compiles it and plays it on the simulated badge. " +
                    "Returns the compiler error with its line, or the test result with size, fuel, speed and sample frames.",
            requiredParameters =
                listOf(ToolParameterDescriptor("source", "The complete WAT source of the program, starting with (module", ToolParameterType.String)),
        ),
        ToolDescriptor(
            name = EDIT,
            description =
                "Replaces one piece of the program text and tests the result like $WRITE. " +
                    "old_text has to occur exactly once in the program, so include enough of the surrounding text.",
            requiredParameters =
                listOf(
                    ToolParameterDescriptor("old_text", "The exact text to replace, as it is in the program", ToolParameterType.String),
                    ToolParameterDescriptor("new_text", "The text to put in its place", ToolParameterType.String),
                ),
        ),
        ToolDescriptor(
            name = READ,
            description = "Returns the current program with line numbers. The user may have changed it since you last wrote it.",
        ),
    )

fun openRouterModel(id: String): LLModel =
    LLModel(
        provider = LLMProvider.OpenRouter,
        id = id,
        capabilities = listOf(LLMCapability.Completion, LLMCapability.Tools, LLMCapability.ToolChoice, LLMCapability.Temperature),
        contextLength = 1_000_000,
        maxOutputTokens = 16_000,
    )

/** What the user is told when a request to the model fails. Never contains the key or what the server sent back. */
internal fun describeFailure(
    cause: Throwable,
    model: String,
): String {
    return when (val status = status(cause)) {
        401, 403 -> "OpenRouter did not accept the API key. Check the key in the settings."
        402 -> "The OpenRouter account has no credit left for this request."
        404, 400 -> "OpenRouter could not run the model \"$model\". Check the model name in the settings."
        408, 429 -> "OpenRouter is busy or the key has reached its rate limit. Try again in a moment."
        null -> "OpenRouter could not be reached. Check the internet connection."
        else -> "OpenRouter answered with an error (HTTP $status). Try again in a moment."
    }
}

private fun retryable(cause: Throwable): Boolean {
    val status = status(cause)
    return status == 429 || status == 408 || (status != null && status >= 500)
}

private fun status(cause: Throwable): Int? =
    generateSequence(cause) { it.cause }.take(8).filterIsInstance<KoogHttpClientException>().firstOrNull()?.statusCode

private fun numbered(source: String) = source.lines().mapIndexed { index, line -> "${index + 1} | $line" }.joinToString("\n")

private fun String.short(limit: Int) = if (length <= limit) this else take(limit).trimEnd() + "..."

/** A change as the lines that went and the lines that came. */
private fun change(
    old: String,
    new: String,
) = (old.lines().map { "- $it" } + new.lines().map { "+ $it" }).joinToString("\n")

private fun plural(
    count: Int,
    word: String,
) = if (count == 1) "1 $word" else "$count ${word}s"

/** How long the conversation of one run may get before the older steps are shortened, in characters. */
private const val COMPACT_ABOVE = 30_000
private const val KEPT_WHOLE = 4
private const val HISTORY_TURNS = 6

private fun size(messages: List<Message>) =
    messages.sumOf { message ->
        message.parts.sumOf {
            when (it) {
                is MessagePart.Text -> it.text.length
                is MessagePart.Tool.Call -> it.args.length
                is MessagePart.Tool.Result -> it.output.length
                // Thoughts stay in the conversation that is sent again, so they take up room as well
                is MessagePart.Reasoning -> (it.content + it.summary.orEmpty()).sumOf(String::length)
                else -> 0
            }
        }
    }

/**
 * Shortens the older steps of a long conversation: programs the model wrote and has replaced since, and
 * the test results of those. The request, and the latest steps with the current program, stay whole.
 */
internal fun compact(messages: MutableList<Message>) {
    if (size(messages) <= COMPACT_ABOVE) return
    for (index in 1 until messages.size - KEPT_WHOLE) {
        messages[index] =
            when (val message = messages[index]) {
                is Message.Assistant ->
                    message.copy(
                        parts =
                            message.parts.map {
                                if (it is MessagePart.Tool.Call && it.tool == WRITE && it.args.length > 200) {
                                    it.copy(args = """{"source":"(an earlier version, left out to save space)"}""")
                                } else {
                                    it
                                }
                            },
                    )
                is Message.User ->
                    message.copy(
                        parts =
                            message.parts.map {
                                if (it is MessagePart.Tool.Result && it.output.length > 400) {
                                    it.copy(parts = listOf(MessagePart.Text(it.output.lineSequence().take(3).joinToString("\n") + "\n(shortened)")))
                                } else {
                                    it
                                }
                            },
                    )
                else -> message
            }
    }
}

/**
 * The answer the frames of a stream add up to. Tool calls keep their arguments as text, also when those were
 * cut off. Thoughts arrive in many pieces, with empty text in between, and are put together again.
 */
private fun assemble(
    frames: List<StreamFrame>,
    end: StreamFrame.End,
): Message.Assistant {
    val thoughts = frames.filterIsInstance<StreamFrame.ReasoningComplete>()
    val thought =
        thoughts.takeIf { it.isNotEmpty() }?.let { pieces ->
            MessagePart.Reasoning(
                content = listOf(pieces.joinToString("") { it.content.joinToString("") }),
                summary = pieces.flatMap { it.summary.orEmpty() }.takeIf { it.isNotEmpty() }?.let { listOf(it.joinToString("")) },
                encrypted = pieces.firstNotNullOfOrNull { it.encrypted },
                id = pieces.firstNotNullOfOrNull { it.id },
            )
        }
    return Message.Assistant(
        parts =
            listOfNotNull(thought) +
                frames.mapNotNull {
                    when (it) {
                        is StreamFrame.TextComplete -> MessagePart.Text(it.text).takeIf { part -> part.text.isNotEmpty() }
                        is StreamFrame.ToolCallComplete -> MessagePart.Tool.Call(id = it.id, tool = it.name, args = it.content)
                        else -> null
                    }
                },
        metaInfo = end.metaInfo,
        finishReason = end.finishReason,
    )
}

/**
 * Writes a badge program from a description: lets the model write and change one draft with a few tools,
 * tells it after every change what the compiler and the simulated badge make of the draft, and goes on
 * until the draft works or a limit is reached. Whether the work is done is decided here, not by the model.
 *
 * The agent can do nothing but change the draft. Sending a program to a badge is left to the user.
 *
 * @param streaming whether to take the answers as they are written, where the client can do that
 */
class ProgramAgent(
    private val client: LLMClientAPI,
    private val model: LLModel,
    private val limits: AgentLimits = AgentLimits(),
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private var streaming: Boolean = true,
) {
    /** Writes or changes a program as [request] asks. */
    suspend fun run(
        request: String,
        source: String,
        onEvent: (AgentEvent) -> Unit = {},
    ): AgentOutcome = run(Turn(TurnKind.REQUEST, request), source, onEvent = onEvent)

    /** Asks the model once and returns its complete answer, telling [onEvent] what arrives meanwhile. */
    private suspend fun ask(
        conversation: Prompt,
        onEvent: (AgentEvent) -> Unit,
    ): Message.Assistant {
        onEvent(AgentEvent.Live(Activity(Activity.Kind.WAITING)))
        if (streaming) {
            val frames = ArrayList<StreamFrame>()
            val text = StringBuilder()
            var kind = Activity.Kind.WAITING
            var characters = 0

            fun arrived(
                next: Activity.Kind,
                piece: String,
                show: Boolean,
            ) {
                if (piece.isEmpty()) return
                if (next != kind) {
                    kind = next
                    characters = 0
                    text.clear()
                }
                characters += piece.length
                if (show) {
                    text.append(piece)
                    if (text.length > 2000) text.deleteRange(0, text.length - 1000)
                }
                onEvent(AgentEvent.Live(Activity(kind, text.toString().takeLast(1000), characters)))
            }
            try {
                client.executeStreaming(conversation, model, TOOLS).collect { frame ->
                    frames += frame
                    when (frame) {
                        is StreamFrame.ReasoningDelta -> arrived(Activity.Kind.THINKING, frame.text ?: frame.summary.orEmpty(), true)
                        is StreamFrame.TextDelta -> arrived(Activity.Kind.ANSWERING, frame.text, true)
                        is StreamFrame.ToolCallDelta -> arrived(Activity.Kind.WRITING, frame.content.orEmpty(), false)
                        else -> Unit
                    }
                }
                frames.filterIsInstance<StreamFrame.End>().lastOrNull()?.let { return assemble(frames, it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cause: Exception) {
                // A refusal of the service, such as a wrong key, is the same without streaming
                if (status(cause)?.let { it >= 300 } == true) throw cause
            }
            // The client or the connection cannot stream: ask the plain way from here on
            streaming = false
            onEvent(AgentEvent.Live(Activity(Activity.Kind.WAITING)))
        }
        return client.execute(conversation, model, TOOLS)
    }

    /**
     * @param turn what the user asked for
     * @param source the program to start from, with the user's own changes, or blank to start a new one
     * @param nudge asked before every request to the model: what the user said meanwhile, or null
     */
    suspend fun run(
        turn: Turn,
        source: String,
        nudge: () -> String? = { null },
        onEvent: (AgentEvent) -> Unit = {},
    ): AgentOutcome {
        val started = timeSource.markNow()
        // The template of a new program is not something the user made: the request starts from nothing
        val fromNothing = turn.kind == TurnKind.RETRY || source.isBlank() || (turn.kind == TurnKind.REQUEST && isStarterProgram(source))
        var draft = if (turn.kind == TurnKind.RETRY) "" else source
        var evaluation: Evaluation? = if (draft.isBlank()) null else evaluate(draft)
        var best: Evaluation? = null
        var changed = false
        var steps = 0
        var inputTokens = 0
        var outputTokens = 0
        var lastFailure: String? = null
        var failureRepeats = 0
        var sentBack = 0
        var askedAboutNoChange = false
        var askedAboutHints = false

        fun entry(entry: TimelineEntry) = onEvent(AgentEvent.Entry(entry))

        entry(TimelineEntry.Request(turn.kind, turn.text))

        val earlier =
            turn.history.takeLast(HISTORY_TURNS).takeIf { it.isNotEmpty() && turn.kind != TurnKind.RETRY }?.joinToString("\n", "Earlier in this conversation:\n", "\n\n") {
                "- The user asked: ${it.request.short(400)}\n  You answered: ${it.answer.short(400)}"
            }.orEmpty()
        val program = "```wat\n${draft.trim()}\n```\n\nIts test result:\n${evaluation?.describe()}"
        val first =
            earlier +
                when {
                    turn.kind == TurnKind.RETRY -> "${turn.text}\n\nAn earlier attempt at this was thrown away. Start from nothing and keep it simple."
                    fromNothing -> turn.text
                    turn.kind == TurnKind.FEEDBACK ->
                        "The user has looked at the program and says: ${turn.text}\n\nThis is the program now, the user may have changed it:\n\n$program"
                    turn.kind == TurnKind.FIX -> "Fix this problem of the program: ${turn.text}\n\nThis is the program now, the user may have changed it:\n\n$program"
                    else -> "${turn.text}\n\nThis is the current program. Change it, or replace it if the request asks for something else.\n\n$program"
                }
        val base =
            prompt("badge-program", LLMParams(maxTokens = 12_000)) {
                system(SYSTEM_PROMPT)
                user(first)
            }
        val messages = base.messages.toMutableList()

        fun tell(text: String) {
            messages += prompt(base) { user(text) }.messages.last()
        }

        fun end(
            end: AgentEnd,
            message: String,
        ): AgentOutcome {
            onEvent(AgentEvent.Live(null))
            // A draft that works beats a later one that does not. The program from before the run is not a draft.
            val latest = evaluation
            val result = latest?.takeIf { it.passed } ?: best ?: latest
            val wrong = result?.takeIf { !it.passed }?.headline()
            val text =
                listOfNotNull(
                    message,
                    wrong?.let { "Still wrong: $it" },
                    "The last version that worked was kept.".takeIf { result != null && result !== latest },
                ).joinToString(" ")
            val passed = result?.passed == true
            entry(TimelineEntry.Ended(end, text, passed, steps, inputTokens, outputTokens, started.elapsedNow().inWholeSeconds.toInt()))
            return AgentOutcome(end, if (changed) result?.source ?: draft else source, passed, text, steps, inputTokens, outputTokens, changed)
        }

        /** Takes [newSource] as the draft and returns what the check makes of it. */
        fun accept(newSource: String): Evaluation {
            draft = newSource
            changed = true
            askedAboutHints = false
            val result = evaluate(newSource)
            evaluation = result
            if (result.passed) best = result
            if (result.failure != null && result.failure == lastFailure) failureRepeats++ else failureRepeats = 1
            lastFailure = result.failure
            onEvent(AgentEvent.Draft(result))
            return result
        }

        /** Does what [call] asks and returns what the model is told, and whether that is an error. */
        fun perform(
            call: MessagePart.Tool.Call,
            cutOff: Boolean,
        ): Pair<String, Boolean> {
            fun refuse(
                title: String,
                error: String,
            ): Pair<String, Boolean> {
                entry(TimelineEntry.Tool(call.tool, title, error = error))
                return error to true
            }
            val arguments =
                try {
                    Json.parseToJsonElement(call.args.ifBlank { "{}" }) as? JsonObject
                } catch (_: SerializationException) {
                    null
                } ?: return refuse(
                    "Sent a broken tool call",
                    if (cutOff) {
                        "The call to ${call.tool} was cut off because the answer got too long. Write a shorter program, with fewer comments."
                    } else {
                        "The arguments of ${call.tool} were not a JSON object. Call it again with valid JSON."
                    },
                )

            fun text(name: String) = (arguments[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
            return when (call.tool) {
                READ -> {
                    entry(TimelineEntry.Tool(READ, "Read the program"))
                    (if (draft.isBlank()) "There is no program yet." else numbered(draft)) to false
                }
                WRITE -> {
                    val newSource = text("source") ?: return refuse("Sent a broken tool call", "$WRITE needs the argument \"source\" with the program text.")
                    val title = if (draft.isBlank() || (fromNothing && !changed)) "Wrote the program" else "Rewrote the program"
                    val result = accept(newSource)
                    entry(TimelineEntry.Tool(WRITE, title, newSource, result.summary()))
                    result.describe() to false
                }
                EDIT -> {
                    val old = text("old_text")
                    val new = text("new_text")
                    if (old == null || new == null) return refuse("Sent a broken tool call", "$EDIT needs the arguments \"old_text\" and \"new_text\".")
                    val at = draft.indexOf(old)
                    when {
                        old.isEmpty() || at < 0 ->
                            refuse("Tried to change text that is not in the program", "old_text does not occur in the program, nothing was changed. Call $READ to see the current text.")
                        draft.indexOf(old, at + 1) >= 0 ->
                            refuse(
                                "Tried to change text that is in the program more than once",
                                "old_text occurs more than once in the program, nothing was changed. Include more of the surrounding text.",
                            )
                        else -> {
                            val result = accept(draft.replaceRange(at, at + old.length, new))
                            val lines = maxOf(old.lines().size, new.lines().size)
                            entry(TimelineEntry.Tool(EDIT, "Changed ${plural(lines, "line")}", change(old, new), result.summary()))
                            result.describe() to false
                        }
                    }
                }
                else -> refuse("Asked for a tool that does not exist", "There is no tool named ${call.tool}. The tools are $WRITE, $EDIT and $READ.")
            }
        }

        /** Sends the model back to work with [text], unless it has been sent back too often. */
        fun sendBack(
            note: String,
            text: String,
        ): Boolean {
            if (++sentBack > 3) return false
            entry(TimelineEntry.Note(note, text))
            tell(text)
            return true
        }

        while (true) {
            when {
                steps >= limits.steps -> return end(AgentEnd.STEP_LIMIT, "Stopped after ${limits.steps} steps.")
                inputTokens + outputTokens >= limits.tokens -> return end(AgentEnd.TOKEN_LIMIT, "Stopped at the limit of ${limits.tokens} tokens.")
                started.elapsedNow() >= limits.time -> return end(AgentEnd.TIME_LIMIT, "Stopped after ${limits.time.inWholeSeconds} seconds.")
                failureRepeats >= limits.sameFailure -> return end(AgentEnd.STUCK, "Stopped because the same problem kept coming back.")
            }
            nudge()?.let {
                entry(TimelineEntry.Request(TurnKind.FEEDBACK, it))
                tell("The user says while you work: $it")
            }
            compact(messages)
            val conversation = base.copy(messages = messages.toList())

            var attempt = 0
            var answer: Message.Assistant? = null
            while (answer == null) {
                try {
                    answer = ask(conversation, onEvent)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (cause: Exception) {
                    if (retryable(cause) && attempt++ < 2) {
                        entry(TimelineEntry.Note("The model is busy, trying again"))
                        delay(2.seconds * attempt)
                    } else {
                        return end(AgentEnd.FAILED, describeFailure(cause, model.id))
                    }
                }
            }
            val response: Message.Assistant = answer
            onEvent(AgentEvent.Live(null))
            steps++
            val calls = response.parts.filterIsInstance<MessagePart.Tool.Call>()
            val said = response.parts.filterIsInstance<MessagePart.Text>().joinToString("") { it.text }.trim()
            val thought = response.parts.filterIsInstance<MessagePart.Reasoning>().joinToString("\n") { (it.content + it.summary.orEmpty()).joinToString("\n") }.trim()
            // A service that does not count the tokens must not get around the limit
            inputTokens += response.metaInfo.inputTokensCount ?: (size(conversation.messages) / 3)
            outputTokens += response.metaInfo.outputTokensCount ?: ((said.length + thought.length + calls.sumOf { it.args.length }) / 3)
            onEvent(AgentEvent.Usage(steps, inputTokens, outputTokens))

            if (thought.isNotEmpty()) entry(TimelineEntry.Reasoning(thought))
            if (said.isNotEmpty()) entry(TimelineEntry.Said(said))
            messages += response

            if (calls.isNotEmpty()) {
                val cutOff = response.finishReason == "length"
                val results =
                    calls.map { call ->
                        val (output, isError) = perform(call, cutOff)
                        MessagePart.Tool.Result(id = call.id, tool = call.tool, parts = listOf(MessagePart.Text(output)), isError = isError)
                    }
                messages += prompt(base) { user { results.forEach { toolResult(it) } } }.messages.last()
                continue
            }

            // The model says it is done. That only counts if the program works and the request was dealt with.
            val current = evaluation
            val waiting = nudge()
            val goesOn =
                when {
                    waiting != null -> {
                        entry(TimelineEntry.Request(TurnKind.FEEDBACK, waiting))
                        tell("The user says: $waiting")
                        true
                    }
                    current == null || (fromNothing && !changed) ->
                        sendBack("The model stopped without writing a program, asking it to write one", "There is no program yet. Write it with $WRITE.")
                            .also { if (!it) return end(AgentEnd.STUCK, "Stopped because the model did not write a program.") }
                    !current.passed ->
                        sendBack(
                            "The model stopped before the program worked, asking it to continue",
                            "The program is not finished, it still fails its test:\n${current.describe()}\n\nFix it with $EDIT or $WRITE.",
                        ).also { if (!it) return end(AgentEnd.STUCK, "Stopped because the model gave up without a working program.") }
                    !changed && !askedAboutNoChange -> {
                        askedAboutNoChange = true
                        sendBack(
                            "The model answered without changing the program, asking whether that is meant",
                            "You have not changed the program. If the request needs a change, make it with $EDIT or $WRITE. " +
                                "If it needs none, say why in one or two sentences.",
                        )
                    }
                    changed && current.hints.isNotEmpty() && !askedAboutHints -> {
                        askedAboutHints = true
                        sendBack(
                            "The program runs, but its pictures look odd, asking the model to compare them with the request",
                            "The program runs, but the check noticed:\n${current.hints.joinToString("\n") { "- $it" }}\n\n" +
                                "Compare the frames with what the user asked for. If something is wrong, fix it. If this is what was asked for, answer the user again.",
                        )
                    }
                    else -> false
                }
            if (!goesOn) {
                return end(
                    AgentEnd.FINISHED,
                    said.ifEmpty { if (changed) "The program is ready." else "The model did not change the program." },
                )
            }
        }
    }
}
