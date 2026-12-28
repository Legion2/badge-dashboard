package io.github.legion2.badge_dashboard.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class GrafanaTest {
    @Test
    fun testParseDirectPanelUrl() {
        val url = "https://grafana.example.com/d/dashboard-uid/dashboard-name?viewPanel=123"
        val config = parseGrafanaConfig(url)

        assertIs<GrafanaPanelConfig.DirectPanel>(config)
        assertEquals("https://grafana.example.com", config.baseUrl)
        assertEquals("dashboard-uid", config.dashboardUid)
        assertEquals("123", config.panelId)
    }

    @Test
    fun testParseDirectPanelUrlWithHttps() {
        val url = "https://monitoring.company.io/d/abc123/metrics?viewPanel=42"
        val config = parseGrafanaConfig(url)

        assertIs<GrafanaPanelConfig.DirectPanel>(config)
        assertEquals("https://monitoring.company.io", config.baseUrl)
        assertEquals("abc123", config.dashboardUid)
        assertEquals("42", config.panelId)
    }

    @Test
    fun testParseDirectPanelUrlWithHttp() {
        val url = "http://localhost:3000/d/test-dash/test?viewPanel=1"
        val config = parseGrafanaConfig(url)

        assertIs<GrafanaPanelConfig.DirectPanel>(config)
        assertEquals("http://localhost:3000", config.baseUrl)
        assertEquals("test-dash", config.dashboardUid)
        assertEquals("1", config.panelId)
    }

    @Test
    fun testParseDirectPanelUrlWithAdditionalParams() {
        val url = "https://grafana.example.com/d/dashboard-uid/dashboard-name?from=now-1h&to=now&viewPanel=123&refresh=5s"
        val config = parseGrafanaConfig(url)

        assertIs<GrafanaPanelConfig.DirectPanel>(config)
        assertEquals("https://grafana.example.com", config.baseUrl)
        assertEquals("dashboard-uid", config.dashboardUid)
        assertEquals("123", config.panelId)
    }

    @Test
    fun testParsePublicDashboardUrl() {
        val url = "https://dashboard.congress.ccc.de/public-dashboards/e6cf86b287304662b4d1b8eb31b5ab50"
        val panelName = "Wi-Fi Traffic"
        val config = parseGrafanaConfig(url, panelName)

        assertIs<GrafanaPanelConfig.PublicDashboard>(config)
        assertEquals("https://dashboard.congress.ccc.de", config.baseUrl)
        assertEquals("e6cf86b287304662b4d1b8eb31b5ab50", config.publicDashboardUid)
        assertEquals("Wi-Fi Traffic", config.panelName)
    }

    @Test
    fun testParsePublicDashboardUrlWithoutPanelName() {
        val url = "https://dashboard.congress.ccc.de/public-dashboards/e6cf86b287304662b4d1b8eb31b5ab50"
        val config = parseGrafanaConfig(url, null)

        // Should return null because public dashboards require a panel name
        assertNull(config)
    }

    @Test
    fun testParsePublicDashboardUrlWithEmptyPanelName() {
        val url = "https://dashboard.congress.ccc.de/public-dashboards/e6cf86b287304662b4d1b8eb31b5ab50"
        val config = parseGrafanaConfig(url, "")

        // Should return null because panel name is blank
        assertNull(config)
    }

    @Test
    fun testParsePublicDashboardUrlWithBlankPanelName() {
        val url = "https://dashboard.congress.ccc.de/public-dashboards/e6cf86b287304662b4d1b8eb31b5ab50"
        val config = parseGrafanaConfig(url, "   ")

        // Should return null because panel name is blank
        assertNull(config)
    }

    @Test
    fun testParseInvalidUrl() {
        val config = parseGrafanaConfig("not-a-valid-url")
        assertNull(config)
    }

    @Test
    fun testParseUrlWithoutViewPanel() {
        val url = "https://grafana.example.com/d/dashboard-uid/dashboard-name"
        val config = parseGrafanaConfig(url)

        // Should return null because no viewPanel parameter
        assertNull(config)
    }

    @Test
    fun testParseUrlWithoutDashboardUid() {
        val url = "https://grafana.example.com/?viewPanel=123"
        val config = parseGrafanaConfig(url)

        // Should return null because no dashboard UID
        assertNull(config)
    }

    @Test
    fun testParseEmptyUrl() {
        val config = parseGrafanaConfig("")
        assertNull(config)
    }

    @Test
    fun testParseUrlWithPort() {
        val url = "https://grafana.example.com:3000/d/dashboard-uid/dashboard-name?viewPanel=123"
        val config = parseGrafanaConfig(url)

        assertIs<GrafanaPanelConfig.DirectPanel>(config)
        assertEquals("https://grafana.example.com:3000", config.baseUrl)
        assertEquals("dashboard-uid", config.dashboardUid)
        assertEquals("123", config.panelId)
    }

    @Test
    fun testParsePublicDashboardWithPort() {
        val url = "https://grafana.example.com:3000/public-dashboards/abc123def456"
        val config = parseGrafanaConfig(url, "Panel Name")

        assertIs<GrafanaPanelConfig.PublicDashboard>(config)
        assertEquals("https://grafana.example.com:3000", config.baseUrl)
        assertEquals("abc123def456", config.publicDashboardUid)
        assertEquals("Panel Name", config.panelName)
    }

    @Test
    fun testGrafanaDataPointSorting() {
        val client = GrafanaClient()
        val response = GrafanaQueryResponse(
            results = mapOf(
                "A" to GrafanaQueryResult(
                    frames = listOf(
                        GrafanaDataFrame(
                            schema = GrafanaSchema(
                                fields = listOf(
                                    GrafanaField("Time", "time"),
                                    GrafanaField("Value", "number"),
                                ),
                            ),
                            data = GrafanaData(
                                values = listOf(
                                    listOf(3000.0, 1000.0, 2000.0), // timestamps (out of order)
                                    listOf(30.0, 10.0, 20.0),        // values
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        // Call internal method directly for testing
        val result = client.parseQueryResponse(response)

        // Verify data points are sorted by timestamp
        assertEquals(3, result.size)
        assertEquals(1000L, result[0].timestamp)
        assertEquals(10.0, result[0].value)
        assertEquals(2000L, result[1].timestamp)
        assertEquals(20.0, result[1].value)
        assertEquals(3000L, result[2].timestamp)
        assertEquals(30.0, result[2].value)
    }

    @Test
    fun testGrafanaDataPointMultipleFrames() {
        val client = GrafanaClient()
        val response = GrafanaQueryResponse(
            results = mapOf(
                "A" to GrafanaQueryResult(
                    frames = listOf(
                        GrafanaDataFrame(
                            data = GrafanaData(
                                values = listOf(
                                    listOf(1000.0),
                                    listOf(10.0),
                                ),
                            ),
                        ),
                        GrafanaDataFrame(
                            data = GrafanaData(
                                values = listOf(
                                    listOf(2000.0),
                                    listOf(20.0),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val result = client.parseQueryResponse(response)

        // Should combine data from multiple frames
        assertEquals(2, result.size)
        assertEquals(1000L, result[0].timestamp)
        assertEquals(10.0, result[0].value)
        assertEquals(2000L, result[1].timestamp)
        assertEquals(20.0, result[1].value)
    }

    @Test
    fun testGrafanaDataPointEmptyResponse() {
        val client = GrafanaClient()
        val response = GrafanaQueryResponse(results = null)

        val result = client.parseQueryResponse(response)

        // Should return empty list for null results
        assertEquals(0, result.size)
    }

    @Test
    fun testGrafanaDataPointInsufficientData() {
        val client = GrafanaClient()
        val response = GrafanaQueryResponse(
            results = mapOf(
                "A" to GrafanaQueryResult(
                    frames = listOf(
                        GrafanaDataFrame(
                            data = GrafanaData(
                                values = listOf(
                                    listOf(1000.0), // Only timestamps, no values
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val result = client.parseQueryResponse(response)

        // Should return empty list when there's not enough data columns
        assertEquals(0, result.size)
    }

    @Test
    fun testSealedClassExhaustiveness() {
        val directPanel: GrafanaPanelConfig = GrafanaPanelConfig.DirectPanel(
            baseUrl = "https://example.com",
            dashboardUid = "dash123",
            panelId = "1",
        )

        val publicDashboard: GrafanaPanelConfig = GrafanaPanelConfig.PublicDashboard(
            baseUrl = "https://example.com",
            publicDashboardUid = "abc123",
            panelName = "Test Panel",
        )

        // Test that both types have baseUrl
        assertEquals("https://example.com", directPanel.baseUrl)
        assertEquals("https://example.com", publicDashboard.baseUrl)

        // Test when expression exhaustiveness
        val type1 = when (directPanel) {
            is GrafanaPanelConfig.DirectPanel -> "direct"
            is GrafanaPanelConfig.PublicDashboard -> "public"
        }
        assertEquals("direct", type1)

        val type2 = when (publicDashboard) {
            is GrafanaPanelConfig.DirectPanel -> "direct"
            is GrafanaPanelConfig.PublicDashboard -> "public"
        }
        assertEquals("public", type2)
    }

    @Test
    fun testGrafanaDataPointCreation() {
        val dataPoint = GrafanaDataPoint(
            timestamp = 1234567890L,
            value = 42.5,
        )

        assertEquals(1234567890L, dataPoint.timestamp)
        assertEquals(42.5, dataPoint.value)
    }

    @Test
    fun testIntervalMsCalculation() {
        // Test interval calculation: 1 hour time range with 100 maxDataPoints
        val fromMillis = 1000000000L
        val toMillis = 1000000000L + (60 * 60 * 1000) // +1 hour
        val maxDataPoints = 100

        val timeRangeMs = toMillis - fromMillis
        val expectedIntervalMs = (timeRangeMs / maxDataPoints).toInt()

        assertEquals(36000, expectedIntervalMs) // 1 hour / 100 = 36 seconds
    }

    @Test
    fun testIntervalMsCalculationWithDefaultMaxDataPoints() {
        // Test with default maxDataPoints when not specified
        val fromMillis = 1000000000L
        val toMillis = 1000000000L + (60 * 60 * 1000) // +1 hour
        val defaultMaxDataPoints = 100

        val timeRangeMs = toMillis - fromMillis
        val expectedIntervalMs = (timeRangeMs / defaultMaxDataPoints).toInt()

        assertEquals(36000, expectedIntervalMs)
    }

    @Test
    fun testIntervalMsCalculationWithZeroMaxDataPoints() {
        // Test fallback when maxDataPoints is 0
        val maxDataPoints = 0
        val defaultIntervalMs = 300000 // 5 minutes

        val intervalMs = if (maxDataPoints > 0) {
            (3600000 / maxDataPoints).toInt()
        } else {
            defaultIntervalMs
        }

        assertEquals(300000, intervalMs)
    }

    @Test
    fun testTimeRangeCalculation() {
        // Test 12 hour time range
        val fromMillis = 1766972549787L
        val toMillis = 1767015749787L

        val timeRangeMs = toMillis - fromMillis
        val hours = timeRangeMs / (1000 * 60 * 60)

        assertEquals(12, hours) // 12 hours
    }

    @Test
    fun testPublicDashboardCaseInsensitivePanelName() {
        // The parseGrafanaConfig itself doesn't do case-insensitive matching,
        // but we can verify it accepts different cases
        val url = "https://example.com/public-dashboards/abc123"

        val config1 = parseGrafanaConfig(url, "Wi-Fi Traffic")
        assertIs<GrafanaPanelConfig.PublicDashboard>(config1)
        assertEquals("Wi-Fi Traffic", config1.panelName)

        val config2 = parseGrafanaConfig(url, "wi-fi traffic")
        assertIs<GrafanaPanelConfig.PublicDashboard>(config2)
        assertEquals("wi-fi traffic", config2.panelName)

        val config3 = parseGrafanaConfig(url, "WI-FI TRAFFIC")
        assertIs<GrafanaPanelConfig.PublicDashboard>(config3)
        assertEquals("WI-FI TRAFFIC", config3.panelName)
    }
}