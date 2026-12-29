package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.wasm.ExamplePrograms
import io.github.legion2.badge_dashboard.wasm.recordings
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalStdlibApi::class)
class BadgeProgramDashboardTest {
    @Test
    fun playsAProgramAsFrames() =
        runTest {
            val frames = BadgeProgramDashboard(flowOf(ExamplePrograms.ripple)).content.take(5).toList()
            assertTrue(frames.all { frame -> frame.bitmap.any { it != 0u.toUByte() } })
            // Each frame is a new picture, as the app drops one that reuses the last array
            assertTrue(frames.zipWithNext().none { (a, b) -> a.bitmap.asByteArray() === b.bitmap.asByteArray() })
        }

    @Test
    fun endsOnTheStatusOfAProgramThatFails() =
        runTest {
            listOf("hostile_loop", "hostile_trap", "hostile_malformed").forEach { name ->
                val frames = simulateOnBadge(recordings.getValue(name).wasm.hexToByteArray()).toList()
                assertTrue(frames.last().bitmap.any { it != 0u.toUByte() }, name)
            }
        }
}
