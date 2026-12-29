package io.github.legion2.badge_dashboard.wasm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalStdlibApi::class)
class CheckTest {
    private fun report(name: String) = checkProgram(recordings.getValue(name).wasm.hexToByteArray())

    /** Slowest frames measured on a badge with no Bluetooth link, in milliseconds. */
    private val measured = mapOf("ripple" to 17.9, "life" to 98.3, "rain" to 3.0, "hostile_loop" to 419.0, "hostile_trap" to 0.6)

    @Test
    fun estimatesFrameTimesCloseToTheBadge() {
        measured.forEach { (name, millis) ->
            val estimate = report(name).slowestFrameMillis
            assertTrue(estimate in millis * 0.8..millis * 1.2, "$name: estimated $estimate ms, measured $millis ms")
        }
    }

    @Test
    fun reportsTheFrameRateTheBadgeReaches() {
        assertEquals(20.0, report("ripple").framesPerSecond)
        assertEquals(20.0, report("rain").framesPerSecond)
        assertTrue(report("life").framesPerSecond in 4.5..6.0)
    }

    @Test
    fun reportsHowAProgramFails() {
        assertEquals(ProgramStatus.OUT_OF_FUEL, report("hostile_loop").status)
        assertEquals(0, report("hostile_loop").failedAtMillis)
        assertEquals(ProgramStatus.TRAPPED, report("hostile_trap").status)
        assertEquals(ProgramStatus.REJECTED, report("hostile_memory").status)
        assertEquals(ProgramStatus.REJECTED, report("hostile_malformed").status)
        assertNull(report("ripple").failedAtMillis)
    }

    @Test
    fun warnsWhenAModuleMayNotFitTheBadge() {
        assertEquals(RamFit.FITS, report("ripple").ramFit)
        assertEquals(RamFit.MAY_NOT_FIT, report("life").ramFit)
    }

    @Test
    fun readsPastedPrograms() {
        val wasm = ExamplePrograms.rain
        assertTrue(wasm.contentEquals(decodeProgram(encodeProgram(wasm).chunked(20).joinToString("\n"))))
        assertNull(decodeProgram("not base64!"))
        assertNull(decodeProgram(""))
    }
}
