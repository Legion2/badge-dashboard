package io.github.legion2.badge_dashboard.ai

import ai.koog.http.client.ktor.KtorKoogHttpClient
import ai.koog.prompt.executor.clients.openrouter.OpenRouterLLMClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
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
    (call ${'$'}set (i32.and (i32.shr_u (local.get ${'$'}t) (i32.const 6)) (i32.const 31)) (i32.const 5) (i32.const 1))))
"""

/** The agent against OpenRouter's wire format, served by a fake HTTP engine. */
class OpenRouterTest {
    private val requests = ArrayList<HttpRequestData>()

    private fun MockRequestHandleScope.json(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun MockRequestHandleScope.completion(message: String) =
        json(
            """{"id":"gen-1","object":"chat.completion","created":1,"model":"$DEFAULT_MODEL","choices":[{"index":0,"finish_reason":"stop","message":$message}],"usage":{"prompt_tokens":1200,"completion_tokens":300,"total_tokens":1500}}""",
        )

    private fun MockRequestHandleScope.error(
        status: Int,
        text: String,
    ) = json("""{"error":{"code":$status,"message":"$text for key $KEY"}}""", HttpStatusCode.fromValue(status))

    private fun agent(handler: suspend MockRequestHandleScope.(turn: Int) -> HttpResponseData): ProgramAgent {
        val http =
            HttpClient(
                MockEngine { request ->
                    requests += request
                    handler(requests.size)
                },
            )
        val client = OpenRouterLLMClient(apiKey = KEY, httpClientFactory = KtorKoogHttpClient.Factory(http))
        return ProgramAgent(client, openRouterModel(DEFAULT_MODEL))
    }

    private fun body(request: HttpRequestData) = Json.parseToJsonElement((request.body as TextContent).text).jsonObject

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
                val outcome = agent { error(status, "No") }.run("a moving dot", GOOD) { if (it is AgentEvent.Step) steps += it.text }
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
            assertEquals(2, requests.size)
        }

    @Test
    fun aBrokenConnectionIsExplained() =
        runTest {
            val outcome = agent { throw kotlinx.io.IOException("connection reset, Authorization: Bearer $KEY") }.run("a moving dot", "")
            assertEquals(AgentEnd.FAILED, outcome.end)
            assertEquals("OpenRouter could not be reached. Check the internet connection.", outcome.message)
        }
}
