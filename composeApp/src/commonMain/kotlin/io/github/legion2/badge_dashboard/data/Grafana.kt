package io.github.legion2.badge_dashboard.data

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Grafana panel configuration types
 */
sealed class GrafanaPanelConfig {
    abstract val baseUrl: String

    /**
     * Regular Grafana panel with direct panel ID
     * Example: https://grafana.example.com/d/dashboard-uid/dashboard-name?viewPanel=123
     */
    data class DirectPanel(
        override val baseUrl: String,
        val dashboardUid: String,
        val panelId: String,
    ) : GrafanaPanelConfig()

    /**
     * Public Grafana dashboard with panel name
     * Example: https://grafana.example.com/public-dashboards/abc123
     * Panel identified by title/name
     */
    data class PublicDashboard(
        override val baseUrl: String,
        val publicDashboardUid: String,
        val panelName: String,
    ) : GrafanaPanelConfig()
}

/**
 * Parses a Grafana URL and panel name to create appropriate configuration.
 * Supports two formats:
 * 1. Regular panel URL: https://grafana.example.com/d/dashboard-uid/dashboard-name?viewPanel=123
 * 2. Public dashboard URL: https://grafana.example.com/public-dashboards/{uid} (requires panelName)
 */
fun parseGrafanaConfig(
    url: String,
    panelName: String? = null,
): GrafanaPanelConfig? {
    try {
        // Extract base URL (protocol + host)
        val baseUrlRegex = Regex("^(https?://[^/]+)")
        val baseUrlMatch = baseUrlRegex.find(url) ?: return null
        val baseUrl = baseUrlMatch.value

        // Check if it's a public dashboard URL
        val publicDashboardRegex = Regex("/public-dashboards/([a-f0-9]+)")
        val publicDashboardMatch = publicDashboardRegex.find(url)

        if (publicDashboardMatch != null) {
            // Public dashboard format - requires panel name
            val publicUid = publicDashboardMatch.groupValues[1]
            if (panelName.isNullOrBlank()) {
                return null // Public dashboards require a panel name
            }
            return GrafanaPanelConfig.PublicDashboard(
                baseUrl = baseUrl,
                publicDashboardUid = publicUid,
                panelName = panelName,
            )
        }

        // Try regular dashboard format with panel ID
        val dashboardUidRegex = Regex("/d/([^/?]+)")
        val dashboardUidMatch = dashboardUidRegex.find(url) ?: return null
        val dashboardUid = dashboardUidMatch.groupValues[1]

        // Extract panel ID from viewPanel parameter
        val panelIdRegex = Regex("[?&]viewPanel=(\\d+)")
        val panelIdMatch = panelIdRegex.find(url) ?: return null
        val panelId = panelIdMatch.groupValues[1]

        return GrafanaPanelConfig.DirectPanel(
            baseUrl = baseUrl,
            dashboardUid = dashboardUid,
            panelId = panelId,
        )
    } catch (e: Exception) {
        return null
    }
}

/**
 * Grafana API response for panel data
 */
@Serializable
data class GrafanaQueryResponse(
    val results: Map<String, GrafanaQueryResult>? = null,
)

@Serializable
data class GrafanaQueryResult(
    val frames: List<GrafanaDataFrame>? = null,
)

@Serializable
data class GrafanaDataFrame(
    val schema: GrafanaSchema? = null,
    val data: GrafanaData? = null,
)

@Serializable
data class GrafanaSchema(
    val fields: List<GrafanaField>? = null,
)

@Serializable
data class GrafanaField(
    val name: String,
    val type: String,
)

@Serializable
data class GrafanaData(
    val values: List<List<Double>>? = null,
)

/**
 * Data point for rendering
 */
data class GrafanaDataPoint(
    val timestamp: Long,
    val value: Double,
)

@Serializable
data class GrafanaPublicDashboard(
    val dashboard: GrafanaDashboard? = null,
)

@Serializable
data class GrafanaDashboard(
    val panels: List<GrafanaPanel>? = null,
)

@Serializable
data class GrafanaPanel(
    val id: Int,
    val title: String? = null,
    val type: String? = null,
)

/**
 * (AI generated)
 *
 * Fetches data from a Grafana panel
 *
 * Supports both regular panels and public dashboards:
 * - DirectPanel: Requires authentication (API key/session) and proper CORS
 * - PublicDashboard: Works without authentication using the public dashboard API
 *
 * The public dashboard query endpoint requires specific parameters:
 * - intervalMs: Calculated from time range and maxDataPoints
 * - maxDataPoints: Extracted from panel configuration
 * - timeRange: Object with from/to timestamps and timezone
 */
class GrafanaClient {
    private val httpClient =
        HttpClient {
            install(ContentNegotiation) {
                json(
                    Json {
                        ignoreUnknownKeys = true
                        isLenient = true
                    },
                )
            }
            expectSuccess = false
        }

    suspend fun fetchPanelData(
        config: GrafanaPanelConfig,
        fromMillis: Long,
        toMillis: Long,
    ): List<GrafanaDataPoint> =
        when (config) {
            is GrafanaPanelConfig.DirectPanel -> fetchDirectPanelData(config, fromMillis, toMillis)
            is GrafanaPanelConfig.PublicDashboard -> fetchPublicDashboardData(config, fromMillis, toMillis)
        }

    private suspend fun fetchDirectPanelData(
        config: GrafanaPanelConfig.DirectPanel,
        fromMillis: Long,
        toMillis: Long,
    ): List<GrafanaDataPoint> {
        try {
            val url = "${config.baseUrl}/api/ds/query"

            val response =
                httpClient.get(url) {
                    parameter("from", fromMillis.toString())
                    parameter("to", toMillis.toString())
                    parameter("panelId", config.panelId)
                }

            if (response.status.value in 200..299) {
                val queryResponse = response.body<GrafanaQueryResponse>()
                return parseQueryResponse(queryResponse)
            }
        } catch (e: Exception) {
            // Silently fail and return empty list
        }

        return emptyList()
    }

    private suspend fun fetchPublicDashboardData(
        config: GrafanaPanelConfig.PublicDashboard,
        fromMillis: Long,
        toMillis: Long,
    ): List<GrafanaDataPoint> {
        try {
            // First, fetch the dashboard definition to find the panel ID by name
            val dashboardUrl = "${config.baseUrl}/api/public/dashboards/${config.publicDashboardUid}"
            println("Fetching dashboard from: $dashboardUrl")
            val dashboardResponse = httpClient.get(dashboardUrl)

            println("Dashboard response status: ${dashboardResponse.status.value}")
            if (dashboardResponse.status.value !in 200..299) {
                println("Dashboard fetch failed with status: ${dashboardResponse.status}")
                return emptyList()
            }

            // Parse as raw JSON first to see the structure
            val rawJson = dashboardResponse.body<kotlinx.serialization.json.JsonElement>()
            println("Raw JSON response: $rawJson")

            val jsonObject = rawJson.jsonObject
            val dashboardElement = jsonObject["dashboard"]?.jsonObject
            val panelsArray = dashboardElement?.get("panels")?.jsonArray

            println("Dashboard panels count: ${panelsArray?.size}")

            var foundPanelId: Int? = null
            var maxDataPoints: Int? = null
            panelsArray?.forEach { panelElement ->
                val panelObj = panelElement.jsonObject
                val panelId = panelObj["id"]?.jsonPrimitive?.intOrNull
                val panelTitle = panelObj["title"]?.jsonPrimitive?.content
                val panelType = panelObj["type"]?.jsonPrimitive?.content
                println("Panel: id=$panelId, title=$panelTitle, type=$panelType")

                if (panelTitle?.equals(config.panelName, ignoreCase = true) == true) {
                    foundPanelId = panelId
                    // Extract maxDataPoints from panel configuration
                    maxDataPoints = panelObj["maxDataPoints"]?.jsonPrimitive?.intOrNull
                }
            }

            if (foundPanelId == null) {
                println("Panel not found with name: ${config.panelName}")
                return emptyList()
            }

            println("Found panel: id=$foundPanelId, maxDataPoints=$maxDataPoints")

            // Now fetch the data for this panel using the public dashboard API
            val dataUrl = "${config.baseUrl}/api/public/dashboards/${config.publicDashboardUid}/panels/$foundPanelId/query"
            println("Fetching data from: $dataUrl")

            // Calculate intervalMs based on time range and maxDataPoints
            val timeRangeMs = toMillis - fromMillis
            val effectiveMaxDataPoints = maxDataPoints ?: 100 // Default to 100 if not specified
            val intervalMs =
                if (effectiveMaxDataPoints > 0) {
                    (timeRangeMs / effectiveMaxDataPoints).toInt()
                } else {
                    300000 // Default 5 minutes
                }

            // Build query payload matching Grafana's format
            val queryPayload =
                mapOf(
                    "intervalMs" to intervalMs,
                    "maxDataPoints" to effectiveMaxDataPoints,
                    "timeRange" to
                        mapOf(
                            "from" to fromMillis.toString(),
                            "to" to toMillis.toString(),
                            "timezone" to "browser",
                        ),
                )
            println("Query payload: $queryPayload")

            val dataResponse =
                httpClient.post(dataUrl) {
                    contentType(ContentType.Application.Json)
                    header("x-grafana-org-id", "1")
                    setBody(queryPayload)
                }

            println("Data response status: ${dataResponse.status.value}")
            if (dataResponse.status.value in 200..299) {
                val rawResponse = dataResponse.body<kotlinx.serialization.json.JsonElement>()
                println("Raw response: $rawResponse")
                val queryResponse = dataResponse.body<GrafanaQueryResponse>()
                val points = parseQueryResponse(queryResponse)
                println("Parsed ${points.size} data points")
                return points
            } else {
                println("Data fetch failed - Response: ${dataResponse.body<String>()}")
            }
        } catch (e: Exception) {
            println("Error fetching public dashboard data: ${e.message}")
            e.printStackTrace()
        }

        return emptyList()
    }

    internal fun parseQueryResponse(response: GrafanaQueryResponse): List<GrafanaDataPoint> {
        val dataPoints = mutableListOf<GrafanaDataPoint>()

        response.results?.values?.forEach { result ->
            result.frames?.forEach { frame ->
                val values = frame.data?.values
                if (values != null && values.size >= 2) {
                    val timestamps = values[0]
                    val data = values[1]

                    timestamps.zip(data).forEach { (timestamp, value) ->
                        dataPoints.add(GrafanaDataPoint(timestamp.toLong(), value))
                    }
                }
            }
        }

        return dataPoints.sortedBy { it.timestamp }
    }
}
