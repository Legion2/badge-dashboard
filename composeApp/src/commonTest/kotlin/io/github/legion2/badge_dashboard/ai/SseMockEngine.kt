package io.github.legion2.badge_dashboard.ai

import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineCapability
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.plugins.sse.DefaultClientSSESession
import io.ktor.client.plugins.sse.SSECapability
import io.ktor.client.plugins.sse.SSEClientContent
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI

/**
 * Ktor's mock engine with one difference: it says it can do server-sent events, which is how OpenRouter
 * streams an answer. The events are read from the body of an ordinary response.
 */
class SseMockEngine(
    private val handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
) : HttpClientEngineBase("sse-mock") {
    override val config = HttpClientEngineConfig()

    override val supportedCapabilities: Set<HttpClientEngineCapability<*>> = setOf(HttpTimeoutCapability, SSECapability)

    @InternalAPI
    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val context = callContext()
        val response = MockRequestHandleScope(context).handler(data)
        val events = data.body as? SSEClientContent
        val stream = response.body as? ByteReadChannel
        val isEvents = response.headers[HttpHeaders.ContentType]?.startsWith("text/event-stream") == true
        // As the real engines do: a stream of events is handed on as a session reading the body
        return if (events != null && stream != null && isEvents && response.statusCode == HttpStatusCode.OK) {
            HttpResponseData(response.statusCode, response.requestTime, response.headers, response.version, DefaultClientSSESession(events, stream), context)
        } else {
            response
        }
    }
}

/** The JSON a request carries, also when it is wrapped for streaming. */
fun HttpRequestData.jsonText(): String {
    var content: OutgoingContent? = body
    while (content != null && content !is TextContent) content = (content as? OutgoingContent.ContentWrapper)?.delegate()
    return (content as TextContent).text
}
