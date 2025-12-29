package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.Message
import io.github.legion2.badge_dashboard.data.PersistentConfig
import io.github.legion2.badge_dashboard.data.renderToFullScreenBitMap
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val githubUserConfigKey = "github_user"

class GitHubStarsDashboard(
    private val config: PersistentConfig,
    private val httpClient: HttpClient,
    private val coroutineScope: CoroutineScope,
) : Dashboard {
    override val name: String = "gitHubUserStars"
    override val displayName: String = "GitHub Stars"

    @OptIn(ExperimentalStdlibApi::class)
    override val content: Flow<FullScreenBitMap> =
        config
            .getConfigAsFlow(githubUserConfigKey)
            .map { it.orEmpty() }
            .transformLatest { user ->
                if (user.isBlank()) {
                    emit(listOf(Message.Segment.Text("No user")))
                    return@transformLatest
                }
                emit(listOf(Message.Segment.Text("Loading")))
                val stars =
                    try {
                        httpClient
                            .get(
                                URLBuilder("https://api.github.com")
                                    .appendPathSegments("users", user, "repos")
                                    .buildString(),
                            ).body<JsonArray>()
                    } catch (e: Exception) {
                        emit(listOf(Message.Segment.Text("Error")))
                        return@transformLatest
                    }.sumOf { it.jsonObject["stargazers_count"]?.jsonPrimitive?.intOrNull ?: 0 }

                emit(
                    listOf(
                        Message.Segment.BitMap("00010103773F0F0F0D0400".hexToByteArray()),
                        Message.Segment.BitMap("000080C0FEFCF0F0C04000".hexToByteArray()),
                        Message.Segment.Text("$stars"),
                    ),
                )
            }.stateIn(
                coroutineScope,
                SharingStarted.WhileSubscribed(),
                listOf(Message.Segment.Text("Loading")),
            ).map {
                it.renderToFullScreenBitMap()
            }
}
