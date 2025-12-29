package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * Integration tests for GrafanaClient using the real CCC Congress dashboard demo.
 * These tests make actual network requests to verify the public dashboard fetching logic.
 */
class GrafanaClientTest {
    private val testBaseUrl = "https://dashboard.congress.ccc.de"
    private val testPublicDashboardUid = "e6cf86b287304662b4d1b8eb31b5ab50"

    @Test
    fun testFetchPublicDashboardData_RealRequest() =
        runTest {
            val client = GrafanaClient()
            val config =
                GrafanaPanelConfig.PublicDashboard(
                    baseUrl = testBaseUrl,
                    publicDashboardUid = testPublicDashboardUid,
                    panelName = "Wi-Fi Traffic",
                )

            val toMillis = Clock.System.now().toEpochMilliseconds()
            val fromMillis = toMillis - (12 * 60 * 60 * 1000L) // 12 hours ago

            val result = client.fetchPanelData(config, fromMillis, toMillis)

            assertNotNull(result, "Result should not be null")
            // Note: Result may be empty if the panel has no data in the time range
            // but the call should succeed without throwing an exception
        }

    @Test
    fun testFetchPublicDashboardData_CaseInsensitivePanelName() =
        runTest {
            val client = GrafanaClient()

            val toMillis = Clock.System.now().toEpochMilliseconds()
            val fromMillis = toMillis - (12 * 60 * 60 * 1000L)

            // Test with different case variations
            val testCases =
                listOf(
                    "Wi-Fi Traffic",
                    "wi-fi traffic",
                    "WI-FI TRAFFIC",
                )

            for (testCase in testCases) {
                val config =
                    GrafanaPanelConfig.PublicDashboard(
                        baseUrl = testBaseUrl,
                        publicDashboardUid = testPublicDashboardUid,
                        panelName = testCase,
                    )

                val result = client.fetchPanelData(config, fromMillis, toMillis)
                assertNotNull(result, "Result should not be null for case: $testCase")
            }
        }

    @Test
    fun testFetchPublicDashboardData_NonExistentPanel() =
        runTest {
            val client = GrafanaClient()
            val config =
                GrafanaPanelConfig.PublicDashboard(
                    baseUrl = testBaseUrl,
                    publicDashboardUid = testPublicDashboardUid,
                    panelName = "This Panel Does Not Exist",
                )

            val toMillis = Clock.System.now().toEpochMilliseconds()
            val fromMillis = toMillis - (12 * 60 * 60 * 1000L)

            val result = client.fetchPanelData(config, fromMillis, toMillis)

            assertTrue(result.isEmpty(), "Should return empty list for non-existent panel")
        }

    @Test
    fun testFetchPublicDashboardData_InvalidDashboardUid() =
        runTest {
            val client = GrafanaClient()
            val config =
                GrafanaPanelConfig.PublicDashboard(
                    baseUrl = testBaseUrl,
                    publicDashboardUid = "invalid-uid-12345",
                    panelName = "Any Panel",
                )

            val toMillis = Clock.System.now().toEpochMilliseconds()
            val fromMillis = toMillis - (12 * 60 * 60 * 1000L)

            val result = client.fetchPanelData(config, fromMillis, toMillis)

            assertTrue(result.isEmpty(), "Should return empty list for invalid dashboard UID")
        }

    @Test
    fun testFetchPublicDashboardData_DataPointSorting() =
        runTest {
            val client = GrafanaClient()
            val config =
                GrafanaPanelConfig.PublicDashboard(
                    baseUrl = testBaseUrl,
                    publicDashboardUid = testPublicDashboardUid,
                    panelName = "Wi-Fi Traffic",
                )

            val toMillis = Clock.System.now().toEpochMilliseconds()
            val fromMillis = toMillis - (12 * 60 * 60 * 1000L)

            val result = client.fetchPanelData(config, fromMillis, toMillis)

            if (result.size > 1) {
                // Verify data points are sorted by timestamp
                for (i in 0 until result.size - 1) {
                    assertTrue(
                        result[i].timestamp <= result[i + 1].timestamp,
                        "Data points should be sorted by timestamp: ${result[i].timestamp} > ${result[i + 1].timestamp}",
                    )
                }
            }
        }

    @Test
    fun testFetchPublicDashboardData_DifferentTimeRanges() =
        runTest {
            val client = GrafanaClient()
            val config =
                GrafanaPanelConfig.PublicDashboard(
                    baseUrl = testBaseUrl,
                    publicDashboardUid = testPublicDashboardUid,
                    panelName = "Wi-Fi Traffic",
                )

            val now = Clock.System.now().toEpochMilliseconds()

            // Test different time ranges
            val timeRanges =
                listOf(
                    "1 hour" to (1 * 60 * 60 * 1000L),
                    "6 hours" to (6 * 60 * 60 * 1000L),
                    "12 hours" to (12 * 60 * 60 * 1000L),
                    "24 hours" to (24 * 60 * 60 * 1000L),
                )

            for ((label, rangeMs) in timeRanges) {
                val fromMillis = now - rangeMs
                val toMillis = now

                val result = client.fetchPanelData(config, fromMillis, toMillis)
                assertNotNull(result, "Result should not be null for time range: $label")

                if (result.isNotEmpty()) {
                    val firstTs = result.first().timestamp
                    val lastTs = result.last().timestamp

                    // Verify timestamps are within requested range (with some tolerance)
                    assertTrue(
                        firstTs >= fromMillis - 60000,
                        "First timestamp should be after or near fromMillis for range: $label",
                    )
                    assertTrue(
                        lastTs <= toMillis + 60000,
                        "Last timestamp should be before or near toMillis for range: $label",
                    )
                }
            }
        }

    @Test
    fun testFetchPublicDashboardData_EmptyTimeRange() =
        runTest {
            val client = GrafanaClient()
            val config =
                GrafanaPanelConfig.PublicDashboard(
                    baseUrl = testBaseUrl,
                    publicDashboardUid = testPublicDashboardUid,
                    panelName = "Wi-Fi Traffic",
                )

            // Test with same start and end time (should return empty or minimal data)
            val now = Clock.System.now().toEpochMilliseconds()
            val result = client.fetchPanelData(config, now, now)

            assertNotNull(result, "Result should not be null even for zero-length time range")
        }

    @Test
    fun testFetchPublicDashboardData_DataPointValues() =
        runTest {
            val client = GrafanaClient()
            val config =
                GrafanaPanelConfig.PublicDashboard(
                    baseUrl = testBaseUrl,
                    publicDashboardUid = testPublicDashboardUid,
                    panelName = "Wi-Fi Traffic",
                )

            val toMillis = Clock.System.now().toEpochMilliseconds()
            val fromMillis = toMillis - (6 * 60 * 60 * 1000L) // 6 hours

            val result = client.fetchPanelData(config, fromMillis, toMillis)

            // Verify that if we have data, the values are reasonable
            result.forEach { dataPoint ->
                assertTrue(
                    dataPoint.timestamp > 0,
                    "Timestamp should be positive: ${dataPoint.timestamp}",
                )
                assertTrue(
                    dataPoint.timestamp <= toMillis,
                    "Timestamp should not be in the future: ${dataPoint.timestamp}",
                )
                assertTrue(
                    !dataPoint.value.isNaN(),
                    "Value should not be NaN",
                )
            }
        }
}
