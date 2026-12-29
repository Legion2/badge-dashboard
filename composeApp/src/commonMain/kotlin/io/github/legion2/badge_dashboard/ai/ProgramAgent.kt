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

/** What the agent is doing, for showing it to the user. */
sealed interface AgentEvent {
    /** One thing the agent did or was told, in plain words. */
    data class Step(
        val text: String,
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

enum class AgentEnd { FINISHED, STEP_LIMIT, TOKEN_LIMIT, TIME_LIMIT, STUCK, FAILED }

/**
 * Where the agent ended.
 *
 * @property source the best program it had: the last one that passed, otherwise the latest
 * @property passed true if [source] compiles and runs on the simulated badge
 * @property message what to tell the user: the model's own words when it finished, otherwise what is still wrong
 */
class AgentOutcome(
    val end: AgentEnd,
    val source: String,
    val passed: Boolean,
    val message: String,
    val steps: Int,
    val inputTokens: Int,
    val outputTokens: Int,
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
    val status = generateSequence(cause) { it.cause }.take(8).filterIsInstance<KoogHttpClientException>().firstOrNull()?.statusCode
    return when (status) {
        401, 403 -> "OpenRouter did not accept the API key. Check the key in the settings."
        402 -> "The OpenRouter account has no credit left for this request."
        404, 400 -> "OpenRouter could not run the model \"$model\". Check the model name in the settings."
        408, 429 -> "OpenRouter is busy or the key has reached its rate limit. Try again in a moment."
        null -> "OpenRouter could not be reached. Check the internet connection."
        else -> "OpenRouter answered with an error (HTTP $status). Try again in a moment."
    }
}

private fun retryable(cause: Throwable): Boolean {
    val status = generateSequence(cause) { it.cause }.take(8).filterIsInstance<KoogHttpClientException>().firstOrNull()?.statusCode
    return status == 429 || status == 408 || (status != null && status >= 500)
}

private fun numbered(source: String) = source.lines().mapIndexed { index, line -> "${index + 1} | $line" }.joinToString("\n")

/**
 * Writes a badge program from a description: lets the model write and change one draft with a few tools,
 * tells it after every change what the compiler and the simulated badge make of the draft, and goes on
 * until the draft works or a limit is reached. Whether the work is done is decided here, not by the model.
 *
 * The agent can do nothing but change the draft. Sending a program to a badge is left to the user.
 */
class ProgramAgent(
    private val client: LLMClientAPI,
    private val model: LLModel,
    private val limits: AgentLimits = AgentLimits(),
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    /**
     * @param request what the user asked for
     * @param source the program to start from, with the user's own changes, or blank to start a new one
     */
    suspend fun run(
        request: String,
        source: String,
        onEvent: (AgentEvent) -> Unit = {},
    ): AgentOutcome {
        val started = timeSource.markNow()
        var draft = source
        var evaluation: Evaluation? = if (source.isBlank()) null else evaluate(source)
        var best: Evaluation? = evaluation?.takeIf { it.passed && source.isNotBlank() }
        var changed = false
        var steps = 0
        var inputTokens = 0
        var outputTokens = 0
        var lastFailure: String? = null
        var failureRepeats = 0
        var nudges = 0

        var conversation: Prompt =
            prompt("badge-program", LLMParams(maxTokens = 12_000)) {
                system(SYSTEM_PROMPT)
                user(
                    if (source.isBlank()) {
                        request
                    } else {
                        "$request\n\nThis is the current program. Change it, or replace it if the request asks for something else.\n\n" +
                            "```wat\n${source.trim()}\n```\n\nIts test result:\n${evaluation?.describe()}"
                    },
                )
            }

        fun end(
            end: AgentEnd,
            message: String,
        ): AgentOutcome {
            // A draft that works beats a later one that does not
            val result = evaluation?.takeIf { it.passed } ?: best ?: evaluation
            val wrong = result?.takeIf { !it.passed }?.describe()?.lineSequence()?.firstOrNull()
            return AgentOutcome(
                end = end,
                source = result?.source ?: draft,
                passed = result?.passed == true,
                message = listOfNotNull(message, wrong?.let { "Still wrong: $it" }).joinToString(" "),
                steps = steps,
                inputTokens = inputTokens,
                outputTokens = outputTokens,
            )
        }

        fun accept(newSource: String): String {
            draft = newSource
            changed = true
            val result = evaluate(newSource)
            evaluation = result
            if (result.passed) best = result
            if (result.failure != null && result.failure == lastFailure) failureRepeats++ else failureRepeats = 1
            lastFailure = result.failure
            onEvent(AgentEvent.Draft(result))
            onEvent(
                AgentEvent.Step(
                    when {
                        result.problem != null -> "Compiler: ${result.problem} (line ${result.position?.line})"
                        result.passed -> "The program runs on the simulated badge"
                        else -> "Test: ${result.describe().lineSequence().first()}"
                    },
                ),
            )
            return result.describe()
        }

        fun perform(call: MessagePart.Tool.Call): Pair<String, Boolean> {
            val arguments =
                try {
                    Json.parseToJsonElement(call.args.ifBlank { "{}" }) as? JsonObject
                } catch (_: SerializationException) {
                    null
                } ?: return "The arguments of ${call.tool} were not a JSON object. Call it again with valid JSON." to true

            fun text(name: String) = (arguments[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
            return when (call.tool) {
                READ -> (if (draft.isBlank()) "There is no program yet." else numbered(draft)) to false
                WRITE -> {
                    val newSource = text("source") ?: return "$WRITE needs the argument \"source\" with the program text." to true
                    onEvent(AgentEvent.Step(if (draft.isBlank()) "Wrote a program" else "Rewrote the program"))
                    accept(newSource) to false
                }
                EDIT -> {
                    val old = text("old_text")
                    val new = text("new_text")
                    if (old == null || new == null) return "$EDIT needs the arguments \"old_text\" and \"new_text\"." to true
                    val first = draft.indexOf(old)
                    when {
                        old.isEmpty() || first < 0 ->
                            "old_text does not occur in the program, nothing was changed. Call $READ to see the current text." to true
                        draft.indexOf(old, first + 1) >= 0 ->
                            "old_text occurs more than once in the program, nothing was changed. Include more of the surrounding text." to true
                        else -> {
                            onEvent(AgentEvent.Step("Changed the program"))
                            accept(draft.replaceRange(first, first + old.length, new)) to false
                        }
                    }
                }
                else -> "There is no tool named ${call.tool}. The tools are $WRITE, $EDIT and $READ." to true
            }
        }

        while (true) {
            when {
                steps >= limits.steps -> return end(AgentEnd.STEP_LIMIT, "Stopped after ${limits.steps} steps.")
                inputTokens + outputTokens >= limits.tokens -> return end(AgentEnd.TOKEN_LIMIT, "Stopped at the limit of ${limits.tokens} tokens.")
                started.elapsedNow() >= limits.time -> return end(AgentEnd.TIME_LIMIT, "Stopped after ${limits.time.inWholeSeconds} seconds.")
                failureRepeats >= limits.sameFailure -> return end(AgentEnd.STUCK, "Stopped because the same problem kept coming back.")
            }

            var attempt = 0
            var answer: Message.Assistant? = null
            while (answer == null) {
                try {
                    answer = client.execute(conversation, model, TOOLS)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (cause: Exception) {
                    if (retryable(cause) && attempt++ < 2) {
                        onEvent(AgentEvent.Step("The model is busy, trying again"))
                        delay(2.seconds * attempt)
                    } else {
                        return end(AgentEnd.FAILED, describeFailure(cause, model.id))
                    }
                }
            }
            val response: Message.Assistant = answer
            steps++
            inputTokens += response.metaInfo.inputTokensCount ?: 0
            outputTokens += response.metaInfo.outputTokensCount ?: 0
            onEvent(AgentEvent.Usage(steps, inputTokens, outputTokens))

            val calls = response.parts.filterIsInstance<MessagePart.Tool.Call>()
            val said = response.parts.filterIsInstance<MessagePart.Text>().joinToString("") { it.text }.trim()

            if (calls.isNotEmpty()) {
                val results =
                    calls.map { call ->
                        val (output, isError) = perform(call)
                        MessagePart.Tool.Result(id = call.id, tool = call.tool, parts = listOf(MessagePart.Text(output)), isError = isError)
                    }
                conversation =
                    prompt(conversation) {
                        message(response)
                        user { results.forEach { toolResult(it) } }
                    }
                continue
            }

            // The model says it is done. That only counts if the program works.
            val current = evaluation
            if (current != null && current.passed && (changed || source.isNotBlank())) {
                return end(AgentEnd.FINISHED, said.ifEmpty { "The program is ready." })
            }
            if (++nudges > 3) return end(AgentEnd.STUCK, "Stopped because the model gave up without a working program.")
            onEvent(AgentEvent.Step("The model stopped before the program worked, asking it to continue"))
            conversation =
                prompt(conversation) {
                    message(response)
                    user(
                        if (current == null) {
                            "There is no program yet. Write it with $WRITE."
                        } else {
                            "The program is not finished, it still fails its test:\n${current.describe()}\n\nFix it with $EDIT or $WRITE."
                        },
                    )
                }
        }
    }
}
