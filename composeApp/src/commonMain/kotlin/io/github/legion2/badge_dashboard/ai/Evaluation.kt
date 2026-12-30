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
 * What a program showed while it was played for the check.
 *
 * @property frames how many frames were drawn
 * @property pictures how many different pictures were among them
 * @property dark frames with no LED lit
 * @property full frames with every LED lit
 * @property lastChangeMillis when the picture changed for the last time, or null if it never did
 * @property columns the columns that were lit at any time, or null if none was
 * @property rows the rows that were lit at any time, or null if none was
 * @property holds for how many frames each picture stayed before it changed, in the order they came
 */
class Motion(
    val frames: Int,
    val pictures: Int,
    val dark: Int,
    val full: Int,
    val lastChangeMillis: Int?,
    val columns: IntRange?,
    val rows: IntRange?,
    val holds: List<Int>,
    val durationMillis: Int,
)

/**
 * What compiling a program text and playing it on the simulated badge gave.
 *
 * @property problem where compiling failed, or null
 * @property position the place in the text the problem or the rejected instruction is at, where known
 * @property motion what the pictures did over the whole check, or null if the program did not get that far
 */
class Evaluation(
    val source: String,
    val compiled: CompiledProgram?,
    val problem: String?,
    val position: SourcePosition?,
    val report: ProgramReport?,
    val samples: List<SampleFrame>,
    val motion: Motion? = null,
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

    /**
     * What looks odd about the pictures of a program that runs: nothing lit, nothing moving, flicker,
     * uneven steps. These may be what was asked for, so they do not make the program fail.
     */
    val hints: List<String>
        get() {
            val motion = motion?.takeIf { passed && it.frames > 1 } ?: return emptyList()
            val seconds = motion.durationMillis / 1000
            return buildList {
                when {
                    motion.dark == motion.frames ->
                        add("Nothing is ever lit: all ${motion.frames} frames are dark. Light LEDs with set(x, y, 1), in every frame.")
                    motion.full == motion.frames -> add("Every LED is lit in every frame, so nothing can be made out.")
                    motion.pictures == 1 ->
                        add("The picture never changes in $seconds s. That is right for a still picture, but an animation has to depend on t or on state kept between frames.")
                    else -> {
                        val last = motion.lastChangeMillis ?: 0
                        if (last < motion.durationMillis * 6 / 10) add("The picture stops changing after ${(last / 100) / 10.0} s and then stands still.")
                        if (motion.dark * 4 >= motion.frames) {
                            add(
                                "${motion.dark} of ${motion.frames} frames are completely dark. Unless it is meant to blink, that is flicker: " +
                                    "every frame starts dark, so draw everything in every frame, not only when something moves.",
                            )
                        }
                        // Steps timed by t that do not match the 50 ms of a frame: a picture stays one frame, then two
                        val holds = motion.holds.dropLast(1)
                        val shortest = holds.minOrNull() ?: 0
                        val longer = holds.count { it == shortest + 1 }
                        if (holds.size >= 12 && shortest in 1..3 && holds.all { it == shortest || it == shortest + 1 } && longer * 8 >= holds.size && longer * 8 <= holds.size * 7) {
                            add(
                                "The steps are uneven: the picture stays for $shortest and for ${shortest + 1} frames in turn, which looks like stutter. " +
                                    "A frame takes 50 ms. Count frames in a global and step every Nth frame instead of deriving steps from t.",
                            )
                        }
                    }
                }
            }
        }
}

/** Plays [program] for [checkMillis] of badge time, keeps the frames at [times] and notes what the pictures did. */
private fun play(
    program: BadgeProgram,
    times: List<Int>,
    checkMillis: Int,
): Pair<List<SampleFrame>, Motion> {
    val wanted = times.toMutableList()
    val samples = ArrayList<SampleFrame>()
    val seen = HashSet<List<Int>>()
    val holds = ArrayList<Int>()
    var previous: IntArray? = null
    var frames = 0
    var dark = 0
    var full = 0
    var lastChange: Int? = null
    var lit = 0
    val everLit = IntArray(DISPLAY_COLUMNS)
    val fullColumn = (1 shl DISPLAY_ROWS) - 1
    for ((time, frame) in program.frames()) {
        val columns = frame.columns ?: break
        if (time > checkMillis) break
        frames++
        if (wanted.isNotEmpty() && time >= wanted.first()) {
            samples += SampleFrame(time, columns.copyOf())
            wanted.removeAt(0)
        }
        seen += columns.asList()
        if (columns.all { it == 0 }) dark++
        if (columns.all { it and fullColumn == fullColumn }) full++
        columns.forEachIndexed { x, column ->
            everLit[x] = everLit[x] or column
            lit = lit or column
        }
        if (previous != null && columns.contentEquals(previous)) {
            holds[holds.lastIndex]++
        } else {
            if (previous != null) lastChange = time
            holds += 1
        }
        previous = columns.copyOf()
    }
    val litColumns = everLit.indices.filter { everLit[it] != 0 }
    val litRows = (0 until DISPLAY_ROWS).filter { lit ushr it and 1 != 0 }
    return samples to
        Motion(
            frames = frames,
            pictures = seen.size,
            dark = dark,
            full = full,
            lastChangeMillis = lastChange,
            columns = litColumns.takeIf { it.isNotEmpty() }?.let { it.first()..it.last() },
            rows = litRows.takeIf { it.isNotEmpty() }?.let { it.first()..it.last() },
            holds = holds,
            durationMillis = checkMillis,
        )
}

/** The times of the frames shown to the model and the user: the start, the next moment, and the rest spread over the check. */
val SAMPLE_TIMES: List<Int> = listOf(0, 500, 2000, 5000, 9500)

/** Compiles [source] and plays it as the badge would. Takes a few milliseconds. */
fun evaluate(
    source: String,
    sampleTimes: List<Int> = SAMPLE_TIMES,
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
        is LoadResult.Loaded -> {
            val (samples, motion) = play(loaded.program, sampleTimes, checkMillis)
            Evaluation(source, compiled, null, null, report, samples, motion)
        }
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

/** The first line of [describe]: whether the program works, and if not what is wrong. */
fun Evaluation.headline(): String {
    if (problem != null) return "COMPILE ERROR at line ${position?.line}, column ${position?.column}: $problem"
    val report = report ?: return "There is no program."
    return when (report.status) {
        ProgramStatus.REJECTED ->
            "REJECTED by the badge: ${report.message}" + (position?.let { " (line ${it.line}, column ${it.column})" }.orEmpty()) +
                when {
                    // What a model writes first, and what to write instead
                    report.message.orEmpty().startsWith("memory of") -> ". Give the size in bytes, like (memory 64 64 (pagesize 1))"
                    report.message.orEmpty().startsWith("unknown import") -> ". Only set, get and rand of the module \"badge\" can be imported"
                    else -> ""
                }
        ProgramStatus.TRAPPED -> "TRAPPED ${report.failedAtMillis} ms after the start: ${report.message}"
        ProgramStatus.OUT_OF_FUEL ->
            "OUT OF FUEL ${report.failedAtMillis} ms after the start: a frame needed more than 1000 fuel. Do less per frame; div and rem cost 3.6 each."
        ProgramStatus.OK ->
            if (report.ramFit == RamFit.TOO_LARGE) "FAILED: runs in the simulator but is too large for the badge" else "OK: ran for ${CHECK_MILLIS / 1000} s without failing"
    }
}

/** What the pictures did, as one line of facts. */
fun Motion.describe(): String =
    "pictures: $pictures different in $frames frames" +
        (if (columns != null && rows != null) ", LEDs lit in columns ${columns.first}..${columns.last} and rows ${rows.first}..${rows.last}" else ", no LED ever lit")

/** The evaluation in the words given to the model: what is wrong and where, or what the program does. */
fun Evaluation.describe(frames: Boolean = true): String {
    if (problem != null) return headline() + (position?.let { excerpt(source, it) }.orEmpty())
    val report = report ?: return headline()
    val size =
        "size: ${report.moduleBytes} bytes, " +
            when (report.ramFit) {
                RamFit.FITS -> "fits the badge"
                RamFit.MAY_NOT_FIT -> "MAY NOT FIT the badge's memory (up to 281 bytes always fits, try to get smaller)"
                RamFit.TOO_LARGE -> "TOO LARGE for the badge's memory (594 bytes is the most that ever fits)"
            }
    val lines = ArrayList<String>()
    lines += headline()
    if (report.status == ProgramStatus.REJECTED) {
        position?.let { lines[0] = lines[0] + excerpt(source, it) }
        lines += size
        return lines.joinToString("\n")
    }
    lines += size
    lines += "fuel: the most expensive frame used ${report.highestGas} of 1000"
    lines += "speed: slowest frame about ${report.slowestFrameMillis.oneDecimal()} ms, ${report.framesPerSecond.oneDecimal()} frames per second" +
        (if (report.slowestFrameMillis > 25) " (frames over 25 ms slow the animation down)" else "")
    motion?.takeIf { it.frames > 0 }?.let { lines += it.describe() }
    hints.forEach { lines += "HINT: $it" }
    if (frames && samples.isNotEmpty()) {
        lines += "frames (# is a lit LED):"
        samples.forEach { lines += "t = ${it.timeMillis} ms, ${it.lit} lit\n${it.asText()}" }
    }
    return lines.joinToString("\n")
}
