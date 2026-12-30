package io.github.legion2.badge_dashboard.ai

import io.github.legion2.badge_dashboard.wasm.APP_EXAMPLES
import io.github.legion2.badge_dashboard.wasm.EXAMPLE_PROGRAMS
import io.github.legion2.badge_dashboard.wasm.ProgramStatus
import io.github.legion2.badge_dashboard.wasm.RamFit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A program of 60 functions: it compiles and runs, but its module is far too large for the badge's memory. */
private val TOO_MANY_FUNCTIONS: String =
    buildString {
        append("(module\n  (import \"badge\" \"set\" (func \$set (param i32 i32 i32)))\n")
        (0 until 60).forEach { append("  (func ${'$'}helper$it (result i32) (i32.const 123456789))\n") }
        append("  (func (export \"frame\") (param \$t i32)\n    (call \$set (i32.const 3) (i32.const 5) (call \$helper39))))\n")
    }

/** Lights every LED of the display in every frame. */
private const val ALL_LIT =
    """(module
  (import "badge" "set" (func ${'$'}set (param i32 i32 i32)))
  (func (export "frame") (param ${'$'}t i32)
    (local ${'$'}x i32) (local ${'$'}y i32)
    (loop ${'$'}rows
      (local.set ${'$'}x (i32.const 0))
      (loop ${'$'}cols
        (call ${'$'}set (local.get ${'$'}x) (local.get ${'$'}y) (i32.const 1))
        (br_if ${'$'}cols (i32.lt_u
          (local.tee ${'$'}x (i32.add (local.get ${'$'}x) (i32.const 1))) (i32.const 44))))
      (br_if ${'$'}rows (i32.lt_u
        (local.tee ${'$'}y (i32.add (local.get ${'$'}y) (i32.const 1))) (i32.const 11))))))
"""

/** A program that does not compile: an instruction the badge does not have. */
private val UNKNOWN_INSTRUCTION: String =
    """(module
  (import "badge" "set" (func ${'$'}set (param i32 i32 i32)))
  (func (export "frame") (param ${'$'}t i32)
    (call ${'$'}set (i32.and (local.get ${'$'}t) (i32.const 31)) (i32.const 5) (i32.const 1))))
""".replace("i32.and", "i32.nand")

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

    @Test
    fun aProgramThatRunsButIsTooLargeIsHandedOverAsTheSizeProblem() {
        val evaluation = evaluate(TOO_MANY_FUNCTIONS)
        assertEquals(ProgramStatus.OK, evaluation.report?.status, evaluation.describe())
        assertEquals(RamFit.TOO_LARGE, evaluation.report?.ramFit, evaluation.describe())
        assertFalse(evaluation.passed, evaluation.describe())
        // The first line says the program runs, so the problem a "Fix this" hands over is the size
        assertTrue(evaluation.lines().first().startsWith("Runs on the badge at"), evaluation.lines().first())
        val problem = evaluation.knownProblem()
        assertEquals("At ${evaluation.report?.moduleBytes} bytes it is too large for the badge's memory.", problem)
    }

    @Test
    fun everyLedLitInEveryFrameIsNotedAsAHint() {
        val evaluation = evaluate(ALL_LIT)
        assertTrue(evaluation.passed, evaluation.describe())
        assertEquals(201, evaluation.motion?.frames, evaluation.describe())
        assertEquals(201, evaluation.motion?.full, evaluation.describe())
        // The same notice is given whether or not the picture changes
        assertEquals(listOf("Every LED is lit in every frame, so nothing can be made out."), evaluation.hints, evaluation.describe())
        assertTrue("HINT: Every LED is lit in every frame" in evaluation.describe(), evaluation.describe())
    }

    @Test
    fun aCompileErrorIsStillHandedOverWithItsLineAndColumn() {
        assertEquals("Line 4, column 17: unknown instruction i32.nand.", evaluate(UNKNOWN_INSTRUCTION).knownProblem())
    }
}
