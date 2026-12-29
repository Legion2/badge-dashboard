package io.github.legion2.badge_dashboard.ai

import io.github.legion2.badge_dashboard.wasm.APP_EXAMPLES
import io.github.legion2.badge_dashboard.wasm.EXAMPLE_PROGRAMS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EvaluationTest {
    @Test
    fun everyExampleShowsSomethingInItsSamples() {
        (EXAMPLE_PROGRAMS + APP_EXAMPLES).forEach { example ->
            val evaluation = evaluate(example.source)
            assertTrue(evaluation.passed, example.name)
            assertEquals(SAMPLE_TIMES.size, evaluation.samples.size, example.name)
            assertTrue(evaluation.samples.any { it.lit > 0 }, example.name + evaluation.samples.map { it.timeMillis to it.lit })
            // The list of programs shows the liveliest of these
            assertTrue(evaluate(example.source, sampleTimes = listOf(300, 900, 1500, 2100)).samples.maxOf { it.lit } > 5, example.name)
        }
    }

    @Test
    fun aFrameIsDescribedRowByRow() {
        val frame = SampleFrame(0, IntArray(DISPLAY_COLUMNS).also { it[0] = 1; it[43] = 1 shl 10 })
        val rows = frame.asText().lines()
        assertEquals(DISPLAY_ROWS, rows.size)
        assertEquals("#" + ".".repeat(43), rows.first())
        assertEquals(".".repeat(43) + "#", rows.last())
        assertEquals(2, frame.lit)
    }
}
