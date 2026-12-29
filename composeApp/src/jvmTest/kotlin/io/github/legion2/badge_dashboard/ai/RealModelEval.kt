package io.github.legion2.badge_dashboard.ai

import ai.koog.http.client.ktor.KtorKoogHttpClient
import ai.koog.prompt.executor.clients.openrouter.OpenRouterLLMClient
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.File
import kotlin.test.Test
import kotlin.time.TimeSource

/** A request to try the agent with. [after] is the request whose result it continues from. */
private class Case(
    val name: String,
    val request: String,
    val heldOut: Boolean = false,
    val after: String? = null,
)

/**
 * Prompts of varying difficulty. The held-out ones are not looked at while the system prompt, the tools
 * or the feedback are changed, so that these do not end up fitted to the prompts they were tried on.
 */
private val CASES =
    listOf(
        Case("line", "a vertical line that moves from left to right, again and again"),
        Case("ball", "a ball bouncing off all four edges"),
        Case("rain", "rain falling"),
        Case("snake", "a snake that chases a dot, and the dot jumps somewhere else when the snake reaches it"),
        Case("counter", "a counter that shows the seconds since the start as a number"),
        Case("fire", "fire burning along the bottom edge"),
        Case("jump", "a little game that plays itself: a dot jumps upwards from platform to platform, like Doodle Jump"),
        Case("ball-slower", "make it half as fast", after = "a ball bouncing off all four edges"),
        Case("line-wider", "make the line three columns wide and let it move from right to left", after = "a vertical line that moves from left to right, again and again"),
        Case("wave", "a sine wave scrolling sideways", heldOut = true),
        Case("stars", "stars twinkling at random places", heldOut = true),
        Case("checker", "a checkerboard that swaps its black and white squares every half second", heldOut = true),
        Case("pong", "pong playing against itself", heldOut = true),
    )

// What OpenRouter lists for the default model, in dollars per token
private const val INPUT_PRICE = 0.015 / 1_000_000
private const val OUTPUT_PRICE = 0.06 / 1_000_000

/**
 * Runs the agent against the real model and writes down how it went, one JSON object per line. This costs
 * money, so it only runs when asked: with BADGE_AGENT_EVAL=1, the key in OPENROUTER_API_KEY and the file to
 * write in BADGE_AGENT_EVAL_OUT. BADGE_AGENT_EVAL_RUNS is how often each request is tried,
 * BADGE_AGENT_EVAL_CASES limits it to some by name, BADGE_AGENT_EVAL_BUDGET is the most dollars to spend,
 * counted from the tokens the service reports. Without the first three the test does nothing.
 */
class RealModelEval {
    @Test
    fun runsTheRequestsAgainstTheRealModel() {
        val key = System.getenv("OPENROUTER_API_KEY")?.takeIf { it.isNotBlank() } ?: return
        if (System.getenv("BADGE_AGENT_EVAL") != "1") return
        val out = File(System.getenv("BADGE_AGENT_EVAL_OUT") ?: return)
        val runs = System.getenv("BADGE_AGENT_EVAL_RUNS")?.toIntOrNull() ?: 2
        val only = System.getenv("BADGE_AGENT_EVAL_CASES")?.split(",")?.toSet()
        val budget = System.getenv("BADGE_AGENT_EVAL_BUDGET")?.toDoubleOrNull() ?: 0.25
        val modelId = System.getenv("BADGE_AGENT_EVAL_MODEL") ?: DEFAULT_MODEL
        var spent = 0.0
        val lock = Any()
        val parallel = Semaphore(6)

        suspend fun attempt(
            request: String,
            source: String,
        ): Pair<AgentOutcome, List<TimelineEntry>> {
            val entries = ArrayList<TimelineEntry>()
            val http = HttpClient()
            try {
                val client = OpenRouterLLMClient(apiKey = key, httpClientFactory = KtorKoogHttpClient.Factory(http))
                val outcome =
                    ProgramAgent(client, openRouterModel(modelId)).run(request, source) { event ->
                        when (event) {
                            is AgentEvent.Entry -> entries += event.entry
                            else -> Unit
                        }
                    }
                synchronized(lock) { spent += outcome.inputTokens * INPUT_PRICE + outcome.outputTokens * OUTPUT_PRICE }
                return outcome to entries
            } finally {
                http.close()
            }
        }

        runBlocking(Dispatchers.Default) {
            CASES
                .filter { only == null || it.name in only }
                .flatMap { case -> (1..runs).map { case to it } }
                .map { (case, run) ->
                    async {
                        parallel.withPermit {
                            if (synchronized(lock) { spent } >= budget) return@withPermit
                            val started = TimeSource.Monotonic.markNow()
                            // A follow-up continues from what the first request gave, which is paid for as well
                            val before = case.after?.let { attempt(it, "").first }
                            val (outcome, entries) = attempt(case.request, before?.source.orEmpty())
                            val evaluation = evaluate(outcome.source)
                            val line =
                                buildJsonObject {
                                    put("case", JsonPrimitive(case.name))
                                    put("heldOut", JsonPrimitive(case.heldOut))
                                    put("run", JsonPrimitive(run))
                                    put("request", JsonPrimitive(case.request))
                                    put("passed", JsonPrimitive(outcome.passed))
                                    put("end", JsonPrimitive(outcome.end.name))
                                    put("steps", JsonPrimitive(outcome.steps))
                                    put("inputTokens", JsonPrimitive(outcome.inputTokens))
                                    put("outputTokens", JsonPrimitive(outcome.outputTokens))
                                    put("dollars", JsonPrimitive(outcome.inputTokens * INPUT_PRICE + outcome.outputTokens * OUTPUT_PRICE))
                                    put("seconds", JsonPrimitive(started.elapsedNow().inWholeSeconds))
                                    put("fuel", JsonPrimitive(evaluation.report?.highestGas))
                                    put("bytes", JsonPrimitive(evaluation.report?.moduleBytes))
                                    put("fit", JsonPrimitive(evaluation.report?.ramFit?.name))
                                    put("failure", JsonPrimitive(evaluation.failure))
                                    put("message", JsonPrimitive(outcome.message))
                                    put("hints", JsonArray(evaluation.hints.map(::JsonPrimitive)))
                                    put("changed", JsonPrimitive(outcome.changed))
                                    // Every step of the run, as the app keeps it with a program
                                    put("log", JsonPrimitive(listOf(RunRecord(modelId, entries).bounded()).asText(outcome.source)))
                                    put("startedFrom", JsonPrimitive(before?.source))
                                    put("source", JsonPrimitive(outcome.source))
                                    put("frames", JsonPrimitive(evaluation.samples.joinToString("\n") { "t=${it.timeMillis}\n${it.asText()}" }))
                                }
                            synchronized(lock) { out.appendText(line.toString() + "\n") }
                        }
                    }
                }.awaitAll()
        }
    }
}
