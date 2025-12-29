package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.GrafanaClient
import io.github.legion2.badge_dashboard.data.Message
import io.github.legion2.badge_dashboard.data.PersistentConfig
import io.github.legion2.badge_dashboard.data.intervalFlow
import io.github.legion2.badge_dashboard.data.parseGrafanaConfig
import io.github.legion2.badge_dashboard.data.renderToFullScreenBitMap
import io.github.legion2.badge_dashboard.render.Renderer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

private const val grafanaPanelUrlConfigKey = "grafana_panel_url"
private const val grafanaPanelNameConfigKey = "grafana_panel_name"

class GrafanaDashboard(
    private val config: PersistentConfig,
) : Dashboard {
    override val name: String = "dashboardGrafana"
    override val displayName: String = "Grafana Panel"

    override val content: Flow<FullScreenBitMap> =
        combine(
            config.getConfigAsFlow(grafanaPanelUrlConfigKey).map { it.orEmpty() },
            config.getConfigAsFlow(grafanaPanelNameConfigKey).map { it.orEmpty() },
            intervalFlow(100.milliseconds).map { Clock.System.now().toEpochMilliseconds() },
        ) { url, panelName, _ ->
            if (url.isBlank()) {
                return@combine listOf(Message.Segment.Text("No URL")).renderToFullScreenBitMap()
            }

            val grafanaConfig = parseGrafanaConfig(url, panelName.ifBlank { null })
            if (grafanaConfig == null) {
                return@combine listOf(Message.Segment.Text("Bad URL")).renderToFullScreenBitMap()
            }

            try {
                val grafanaClient = GrafanaClient()
                val now = Clock.System.now().toEpochMilliseconds()
                val from = now - (60 * 60 * 1000) // Last hour
                val dataPoints = grafanaClient.fetchPanelData(grafanaConfig, from, now)

                if (dataPoints.isEmpty()) {
                    return@combine listOf(Message.Segment.Text("No data")).renderToFullScreenBitMap()
                }

                // Convert to chart format (timestamp, value) pairs
                val chartData = dataPoints.map { it.timestamp.toDouble() to it.value }

                val renderer = Renderer(width = 44, height = 11)
                renderer.drawLineChart(chartData)
                renderer.renderToBitMap()
            } catch (e: Exception) {
                listOf(Message.Segment.Text("Error")).renderToFullScreenBitMap()
            }
        }
}
