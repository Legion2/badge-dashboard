package io.github.legion2.badge_dashboard.ai

import ai.koog.http.client.ktor.KtorKoogHttpClient
import ai.koog.prompt.executor.clients.openrouter.OpenRouterLLMClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val KEY = "test-key-0123456789abcdef"

private const val GOOD =
    """(module
  (import "badge" "set" (func ${'$'}set (param i32 i32 i32)))
  (func (export "frame") (param ${'$'}t i32)
    (call ${'$'}set (i32.and (i32.div_u (local.get ${'$'}t) (i32.const 50)) (i32.const 31)) (i32.const 5) (i32.const 1))))
"""

/** The agent against OpenRouter's wire format, served by a fake HTTP engine. */
class OpenRouterTest {
    private val requests = ArrayList<HttpRequestData>()

    private fun MockRequestHandleScope.json(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private val usage = """{"prompt_tokens":1200,"completion_tokens":300,"total_tokens":1500}"""

    /** [message] as OpenRouter sends it: in pieces as server-sent events when the request asked for a stream, otherwise at once. */
    private fun MockRequestHandleScope.completion(
        message: String,
        finishReason: String = "stop",
        usage: String? = this@OpenRouterTest.usage,
    ): HttpResponseData {
        if (!streamed.last()) {
            return json(
                """{"id":"gen-1","object":"chat.completion","created":1,"model":"$DEFAULT_MODEL","choices":[{"index":0,"finish_reason":"$finishReason","message":$message}],"usage":$usage}""",
            )
        }
        val fields = Json.parseToJsonElement(message).jsonObject

        fun chunk(
            delta: String,
            finish: String? = null,
            usage: String? = null,
        ) = """data: {"id":"gen-1","object":"chat.completion.chunk","created":1,"model":"$DEFAULT_MODEL","choices":[{"index":0,"delta":$delta,"finish_reason":${finish?.let { "\"$it\"" }}}]${usage?.let { ""","usage":$it""" }.orEmpty()}}"""
        val chunks = ArrayList<String>()
        chunks += ": OPENROUTER PROCESSING"
        (fields["reasoning"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.chunked(9)?.forEach { chunks += chunk("""{"role":"assistant","content":"","reasoning":${JsonPrimitive(it)}}""") }
        (fields["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.chunked(7)?.forEach { chunks += chunk("""{"role":"assistant","content":${JsonPrimitive(it)}}""") }
        fields["tool_calls"]?.jsonArray?.forEachIndexed { index, call ->
            val function = call.jsonObject.getValue("function").jsonObject
            val arguments = function.getValue("arguments").jsonPrimitive.content
            val id = call.jsonObject.getValue("id")
            chunks += chunk("""{"role":"assistant","content":null,"tool_calls":[{"index":$index,"id":$id,"type":"function","function":{"name":${function.getValue("name")},"arguments":""}}]}""")
            arguments.chunked(40).forEach { chunks += chunk("""{"role":"assistant","content":null,"tool_calls":[{"index":$index,"function":{"arguments":${JsonPrimitive(it)}}}]}""") }
        }
        chunks += chunk("""{"role":"assistant","content":""}""", finishReason)
        chunks += chunk("""{"role":"assistant","content":""}""", usage = usage)
        chunks += "data: [DONE]"
        return respond(chunks.joinToString("\n\n", postfix = "\n\n"), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
    }

    private fun MockRequestHandleScope.error(
        status: Int,
        text: String,
    ) = json("""{"error":{"code":$status,"message":"$text for key $KEY"}}""", HttpStatusCode.fromValue(status))

    /** Whether each request asked for its answer as a stream. */
    private val streamed = ArrayList<Boolean>()

    private fun agent(
        streaming: Boolean = true,
        handler: suspend MockRequestHandleScope.(turn: Int) -> HttpResponseData,
    ): ProgramAgent {
        val http =
            HttpClient(
                SseMockEngine { request ->
                    requests += request
                    streamed += body(request)["stream"]?.jsonPrimitive?.content == "true"
                    handler(requests.size)
                },
            )
        val client = OpenRouterLLMClient(apiKey = KEY, httpClientFactory = KtorKoogHttpClient.Factory(http))
        return ProgramAgent(client, openRouterModel(DEFAULT_MODEL), streaming = streaming)
    }

    private fun body(request: HttpRequestData) = Json.parseToJsonElement(request.jsonText()).jsonObject

    @Test
    fun writesAProgramThroughToolCallsOverHttp() =
        runTest {
            val arguments = JsonPrimitive(buildJsonObject { put("source", JsonPrimitive(GOOD)) }.toString())
            val outcome =
                agent { turn ->
                    if (turn == 1) {
                        completion("""{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"write_program","arguments":$arguments}}]}""")
                    } else {
                        completion("""{"role":"assistant","content":"A dot moving along the middle."}""")
                    }
                }.run("a moving dot", "")
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(GOOD, outcome.source)
            assertEquals("A dot moving along the middle.", outcome.message)
            assertEquals(2400, outcome.inputTokens)
            assertEquals(600, outcome.outputTokens)

            val first = requests.first()
            assertEquals("https://openrouter.ai/api/v1/chat/completions", first.url.toString())
            assertEquals("Bearer $KEY", first.headers[HttpHeaders.Authorization])
            // Nothing that says who is asking
            assertEquals(null, first.headers["HTTP-Referer"])
            assertEquals(null, first.headers["X-Title"])
            assertEquals(null, first.headers[HttpHeaders.Referrer])
            val sent = body(first)
            assertEquals(DEFAULT_MODEL, sent.getValue("model").jsonPrimitive.content)
            assertEquals(null, sent["user"])
            assertEquals(
                listOf("write_program", "edit_program", "read_program"),
                sent.getValue("tools").jsonArray.map { it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content },
            )
            assertEquals(listOf("system", "user"), sent.getValue("messages").jsonArray.map { it.jsonObject.getValue("role").jsonPrimitive.content })

            // The second request hands the test result back as the answer to the call
            val messages = body(requests[1]).getValue("messages").jsonArray.map { it.jsonObject }
            assertEquals(listOf("system", "user", "assistant", "tool"), messages.map { it.getValue("role").jsonPrimitive.content })
            assertEquals("call_1", messages.last().getValue("tool_call_id").jsonPrimitive.content)
            assertTrue(messages.last().getValue("content").jsonPrimitive.content.startsWith("OK: ran for 10 s"))
        }

    @Test
    fun errorsOfTheServiceAreExplainedWithoutTheKey() =
        runTest {
            val expected =
                mapOf(
                    401 to "OpenRouter did not accept the API key. Check the key in the settings.",
                    402 to "The OpenRouter account has no credit left for this request.",
                    404 to "OpenRouter could not run the model \"$DEFAULT_MODEL\". Check the model name in the settings.",
                    429 to "OpenRouter is busy or the key has reached its rate limit. Try again in a moment.",
                    503 to "OpenRouter answered with an error (HTTP 503). Try again in a moment.",
                )
            expected.forEach { (status, message) ->
                requests.clear()
                val steps = ArrayList<String>()
                val outcome = agent { error(status, "No") }.run("a moving dot", GOOD) { if (it is AgentEvent.Entry) steps += it.entry.toString() }
                assertEquals(AgentEnd.FAILED, outcome.end, "$status")
                assertEquals(message, outcome.message)
                assertFalse(KEY in outcome.message || steps.any { KEY in it })
                // The program the user had is still theirs
                assertEquals(GOOD, outcome.source)
                assertTrue(outcome.passed)
                assertEquals(if (status == 429 || status == 503) 3 else 1, requests.size, "$status")
            }
        }

    @Test
    fun aBusyServiceIsAskedAgain() =
        runTest {
            val outcome =
                agent { turn ->
                    if (turn == 1) error(429, "Slow down") else completion("""{"role":"assistant","content":"It already moves."}""")
                }.run("make it move", GOOD)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            // Refused once, answered, and asked once more whether no change is meant
            assertEquals(3, requests.size)
        }

    @Test
    fun aBrokenConnectionIsExplained() =
        runTest {
            val outcome = agent { throw kotlinx.io.IOException("connection reset, Authorization: Bearer $KEY") }.run("a moving dot", "")
            assertEquals(AgentEnd.FAILED, outcome.end)
            assertEquals("OpenRouter could not be reached. Check the internet connection.", outcome.message)
        }

    @Test
    fun theAnswerArrivesAsAStreamWithTheModelsThoughts() =
        runTest {
            val arguments = JsonPrimitive(buildJsonObject { put("source", JsonPrimitive(GOOD)) }.toString())
            val events = ArrayList<AgentEvent>()
            val outcome =
                agent { turn ->
                    if (turn == 1) {
                        completion(
                            """{"role":"assistant","content":null,"reasoning":"The dot needs one call to set.","tool_calls":[{"id":"call_1","type":"function","function":{"name":"write_program","arguments":$arguments}}]}""",
                            finishReason = "tool_calls",
                        )
                    } else {
                        completion("""{"role":"assistant","content":"A dot moving along the middle."}""")
                    }
                }.run("a moving dot", "", events::add)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(GOOD, outcome.source)
            assertEquals(listOf(true, true), streamed)
            // The counts come with the last piece of the stream
            assertEquals(2400, outcome.inputTokens)
            assertEquals(600, outcome.outputTokens)
            val entries = events.filterIsInstance<AgentEvent.Entry>().map { it.entry }
            assertEquals(TimelineEntry.Reasoning("The dot needs one call to set."), entries[1])
            assertEquals("Wrote the program", (entries[2] as TimelineEntry.Tool).title)
            val live = events.filterIsInstance<AgentEvent.Live>().mapNotNull { it.activity }
            // Thoughts and the answer grow piece by piece, the program is counted while it is written
            assertTrue(live.any { it.kind == Activity.Kind.THINKING && it.text == "The dot n" })
            assertTrue(live.any { it.kind == Activity.Kind.THINKING && it.text == "The dot needs one call to set." })
            assertTrue(live.filter { it.kind == Activity.Kind.WRITING }.map { it.characters }.let { it.size > 3 && it == it.sorted() && it.last() == arguments.content.length })
            assertTrue(live.any { it.kind == Activity.Kind.ANSWERING && it.text == "A dot m" })
            // The second request hands the answer of the stream back as it was
            val messages = body(requests[1]).getValue("messages").jsonArray.map { it.jsonObject }
            assertEquals(listOf("system", "user", "assistant", "tool"), messages.map { it.getValue("role").jsonPrimitive.content })
            assertEquals(GOOD, Json.parseToJsonElement(messages[2].getValue("tool_calls").jsonArray.single().jsonObject.getValue("function").jsonObject.getValue("arguments").jsonPrimitive.content).jsonObject.getValue("source").jsonPrimitive.content)
        }

    @Test
    fun aServiceThatAnswersAStreamWithSomethingElseIsAskedThePlainWay() =
        runTest {
            val arguments = JsonPrimitive(buildJsonObject { put("source", JsonPrimitive(GOOD)) }.toString())
            var plain = 0
            val outcome =
                agent {
                    when {
                        streamed.last() -> json("""{"note":"no streams here"}""")
                        ++plain == 1 -> completion("""{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"write_program","arguments":$arguments}}]}""")
                        else -> completion("""{"role":"assistant","content":"A dot moving along the middle."}""")
                    }
                }.run("a moving dot", "")
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(GOOD, outcome.source)
            // Tried once, and not again in this run
            assertEquals(listOf(true, false, false), streamed)
        }

    @Test
    fun aStreamWithoutTokenCountsIsEstimated() =
        runTest {
            val outcome = agent { completion("""{"role":"assistant","content":"It already moves."}""", usage = null) }.run("make it move", GOOD)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertTrue(outcome.inputTokens > 4000 && outcome.outputTokens in 5..20, "${outcome.inputTokens} ${outcome.outputTokens}")
        }

    @Test
    fun withoutStreamingTheAnswerIsTakenAtOnce() =
        runTest {
            val outcome = agent(streaming = false) { completion("""{"role":"assistant","content":"It already moves.","reasoning":"Nothing to do."}""") }.run("make it move", GOOD)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(listOf(false, false), streamed)
        }
}
