package io.github.legion2.badge_dashboard.ai

import io.github.legion2.badge_dashboard.wasm.BadgeProgram
import io.github.legion2.badge_dashboard.wasm.CompiledProgram
import io.github.legion2.badge_dashboard.wasm.LoadResult
import io.github.legion2.badge_dashboard.wasm.ProgramReport
import io.github.legion2.badge_dashboard.wasm.ProgramStatus
import io.github.legion2.badge_dashboard.wasm.RamFit
import io.github.legion2.badge_dashboard.wasm.SourcePosition
import io.github.legion2.badge_dashboard.wasm.WatError
import io.github.legion2.badge_dashboard.wasm.checkProgram
import io.github.legion2.badge_dashboard.wasm.compileWat
import io.github.legion2.badge_dashboard.wasm.frames
import kotlin.math.roundToInt

const val DISPLAY_COLUMNS = 44
const val DISPLAY_ROWS = 11

/** How long a program is played to check it, in milliseconds of badge time. */
const val CHECK_MILLIS = 10_000

/** A frame as the lit columns of the display, with row 0 in the lowest bit. */
class SampleFrame(
    val timeMillis: Int,
    val columns: IntArray,
) {
    val lit: Int get() = columns.sumOf { it.countOneBits() }

    fun asText(): String =
        (0 until DISPLAY_ROWS).joinToString("\n") { y ->
            (0 until DISPLAY_COLUMNS).joinToString("") { x -> if (columns[x] ushr y and 1 != 0) "#" else "." }
        }
}

/**
 * What compiling a program text and playing it on the simulated badge gave.
 *
 * @property problem where compiling failed, or null
 * @property position the place in the text the problem or the rejected instruction is at, where known
 */
class Evaluation(
    val source: String,
    val compiled: CompiledProgram?,
    val problem: String?,
    val position: SourcePosition?,
    val report: ProgramReport?,
    val samples: List<SampleFrame>,
) {
    /** True if the program can go on a badge: it compiles, runs through and is not too large. */
    val passed: Boolean
        get() = report?.status == ProgramStatus.OK && report.ramFit != RamFit.TOO_LARGE

    /** One line that is the same whenever the same thing is wrong. */
    val failure: String?
        get() =
            when {
                problem != null -> "compile: $problem at $position"
                report == null -> "no program"
                report.status != ProgramStatus.OK -> "${report.status}: ${report.message}"
                report.ramFit == RamFit.TOO_LARGE -> "too large"
                else -> null
            }
}

private fun pick(
    program: BadgeProgram,
    times: List<Int>,
): List<SampleFrame> {
    val wanted = times.toMutableList()
    val samples = ArrayList<SampleFrame>()
    for ((time, frame) in program.frames()) {
        val columns = frame.columns ?: break
        if (wanted.isEmpty()) break
        if (time >= wanted.first()) {
            samples += SampleFrame(time, columns)
            wanted.removeAt(0)
        }
    }
    return samples
}

/** Compiles [source] and plays it as the badge would. Takes a few milliseconds. */
fun evaluate(
    source: String,
    sampleTimes: List<Int> = listOf(0, 400, 1500, 4000),
    checkMillis: Int = CHECK_MILLIS,
): Evaluation {
    val compiled =
        try {
            compileWat(source)
        } catch (error: WatError) {
            return Evaluation(source, null, error.message, error.position, null, emptyList())
        }
    val report = checkProgram(compiled.wasm, checkMillis)
    return when (val loaded = BadgeProgram.load(compiled.wasm, seed = 0x2545F491)) {
        is LoadResult.Failed -> Evaluation(source, compiled, null, loaded.offset?.let(compiled::positionOf), report, emptyList())
        is LoadResult.Loaded -> Evaluation(source, compiled, null, null, report, pick(loaded.program, sampleTimes))
    }
}

private fun Double.oneDecimal() = ((this * 10).roundToInt() / 10.0).toString()

private fun excerpt(
    source: String,
    position: SourcePosition,
): String {
    val line = source.lines().getOrNull(position.line - 1) ?: return ""
    return "\n${position.line} | $line\n" + " ".repeat(position.line.toString().length + 3 + position.column - 1) + "^"
}

/** The evaluation in the words given to the model: what is wrong and where, or what the program does. */
fun Evaluation.describe(): String {
    if (problem != null) {
        return "COMPILE ERROR at line ${position?.line}, column ${position?.column}: $problem" + (position?.let { excerpt(source, it) }.orEmpty())
    }
    val report = report ?: return "There is no program."
    val size =
        "size: ${report.moduleBytes} bytes, " +
            when (report.ramFit) {
                RamFit.FITS -> "fits the badge"
                RamFit.MAY_NOT_FIT -> "MAY NOT FIT the badge's memory (up to 281 bytes always fits, try to get smaller)"
                RamFit.TOO_LARGE -> "TOO LARGE for the badge's memory (594 bytes is the most that ever fits)"
            }
    val lines = ArrayList<String>()
    when (report.status) {
        ProgramStatus.REJECTED -> {
            lines += "REJECTED by the badge: ${report.message}" + (position?.let { " (line ${it.line}, column ${it.column})" + excerpt(source, it) }.orEmpty())
            lines += size
            return lines.joinToString("\n")
        }
        ProgramStatus.TRAPPED -> lines += "TRAPPED ${report.failedAtMillis} ms after the start: ${report.message}"
        ProgramStatus.OUT_OF_FUEL ->
            lines += "OUT OF FUEL ${report.failedAtMillis} ms after the start: a frame needed more than 1000 fuel. Do less per frame; div and rem cost 3.6 each."
        ProgramStatus.OK ->
            lines += if (report.ramFit == RamFit.TOO_LARGE) "FAILED: runs in the simulator but is too large for the badge" else "OK: ran for ${CHECK_MILLIS / 1000} s without failing"
    }
    lines += size
    lines += "fuel: the most expensive frame used ${report.highestGas} of 1000"
    lines += "speed: slowest frame about ${report.slowestFrameMillis.oneDecimal()} ms, ${report.framesPerSecond.oneDecimal()} frames per second" +
        (if (report.slowestFrameMillis > 25) " (frames over 25 ms slow the animation down)" else "")
    if (samples.isNotEmpty()) {
        if (samples.all { it.lit == 0 }) lines += "WARNING: every sampled frame is completely dark."
        if (samples.size > 1 && samples.all { it.columns.contentEquals(samples.first().columns) }) lines += "WARNING: the sampled frames are all the same, nothing moves."
        lines += "frames (# is a lit LED):"
        samples.forEach { lines += "t = ${it.timeMillis} ms, ${it.lit} lit\n${it.asText()}" }
    }
    return lines.joinToString("\n")
}
