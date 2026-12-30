package io.github.legion2.badge_dashboard.ai

import io.github.legion2.badge_dashboard.wasm.ProgramReport
import io.github.legion2.badge_dashboard.wasm.ProgramStatus
import io.github.legion2.badge_dashboard.wasm.RamFit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** What the user wants from a run of the assistant. */
enum class TurnKind {
    /** A description of what the badge should show. */
    REQUEST,

    /** The user's words about what is wrong with the program as it is. */
    FEEDBACK,

    /** The problem the check found, handed over without typing. */
    FIX,

    /** The first request once more, starting from nothing. */
    RETRY,
}

enum class AgentEnd { FINISHED, STEP_LIMIT, TOKEN_LIMIT, TIME_LIMIT, STUCK, FAILED, STOPPED }

/** A frame as it is kept with a run: three hex digits per column, row 0 in the lowest bit. */
@Serializable
data class KeptFrame(
    val timeMillis: Int,
    val columns: String,
) {
    fun toColumns(): IntArray = IntArray(columns.length / 3) { columns.substring(it * 3, it * 3 + 3).toInt(16) }
}

fun SampleFrame.keep() = KeptFrame(timeMillis, columns.joinToString("") { (it and 0xfff).toString(16).padStart(3, '0') })

/**
 * What the check made of a draft, in the words shown to the user.
 *
 * @property ok true if the draft could go on a badge
 * @property lines the first says whether it works or what is wrong and where, the others give fuel, speed and size
 * @property hints what looks odd about the pictures although the program runs
 * @property line the line of the program text the problem is at, where known
 */
@Serializable
data class CheckSummary(
    val ok: Boolean,
    val lines: List<String>,
    val hints: List<String> = emptyList(),
    val frames: List<KeptFrame> = emptyList(),
    val line: Int? = null,
)

private fun Double.oneDecimal() = ((this * 10).roundToInt() / 10.0).toString()

/** What the badge would make of a program, in the words of someone who wants to fix it. */
fun ProgramReport.lines(): List<String> =
    listOfNotNull(
        when (status) {
            ProgramStatus.OK -> "Runs on the badge at ${framesPerSecond.oneDecimal()} frames per second."
            ProgramStatus.REJECTED -> "The badge rejects this program: $message."
            ProgramStatus.TRAPPED -> "Fails after ${failedAtMillis ?: 0} ms: $message."
            ProgramStatus.OUT_OF_FUEL -> "Stopped after ${failedAtMillis ?: 0} ms: a frame used all its fuel."
        },
        "Slowest frame about ${slowestFrameMillis.oneDecimal()} ms, using $highestGas of 1000 fuel."
            .takeIf { status != ProgramStatus.REJECTED },
        "Frames over 25 ms slow the animation down.".takeIf { status == ProgramStatus.OK && slowestFrameMillis > 25 },
        when (ramFit) {
            RamFit.FITS -> "$moduleBytes bytes, fits the badge's memory."
            RamFit.MAY_NOT_FIT -> "At $moduleBytes bytes it may not fit the badge's memory. Only the badge can tell."
            RamFit.TOO_LARGE -> "At $moduleBytes bytes it is too large for the badge's memory."
        },
    )

/** What to tell about a program text: where it does not compile, or what the badge makes of it. */
fun Evaluation.lines(): List<String> =
    when {
        problem != null -> listOf("Line ${position?.line}, column ${position?.column}: $problem.")
        report == null -> emptyList()
        else -> report.lines().mapIndexed { index, line -> if (index == 0 && position != null) "$line (line ${position.line}, column ${position.column})" else line }
    }

/** The problem a "Fix this" hands to the model, in the user's words, or null if the program can go on a badge. */
fun Evaluation.knownProblem(): String? {
    if (passed || (problem == null && report == null)) return null
    // A program that runs but is too large has its success line first, so hand over what really failed
    if (problem == null && report?.status == ProgramStatus.OK) return report.lines().lastOrNull()
    return lines().firstOrNull()
}

fun Evaluation.summary() = CheckSummary(passed, lines(), hints, samples.map { it.keep() }, position?.line)

/** One thing that happened in a run, in the order it happened. */
@Serializable
sealed interface TimelineEntry {
    /** What the user asked for or said. */
    @Serializable
    @SerialName("request")
    data class Request(
        val kind: TurnKind,
        val text: String,
    ) : TimelineEntry

    /** What the model thought before it answered, where its provider hands that out. */
    @Serializable
    @SerialName("reasoning")
    data class Reasoning(
        val text: String,
    ) : TimelineEntry

    /** What the model said. */
    @Serializable
    @SerialName("said")
    data class Said(
        val text: String,
    ) : TimelineEntry

    /**
     * A tool the model used.
     *
     * @property title what it did, in plain words
     * @property detail the program text it wrote, or the exact change as lines starting with - and +
     * @property check what the compiler and the simulated badge made of the result, if the program changed
     * @property error why the call did nothing, if it did nothing
     */
    @Serializable
    @SerialName("tool")
    data class Tool(
        val tool: String,
        val title: String,
        val detail: String = "",
        val check: CheckSummary? = null,
        val error: String? = null,
    ) : TimelineEntry

    /** Something the app did or told the model on its own. [detail] is what the model was told. */
    @Serializable
    @SerialName("note")
    data class Note(
        val text: String,
        val detail: String = "",
    ) : TimelineEntry

    /** Why the run ended and what it left. */
    @Serializable
    @SerialName("ended")
    data class Ended(
        val end: AgentEnd,
        val message: String,
        val passed: Boolean,
        val steps: Int = 0,
        val inputTokens: Int = 0,
        val outputTokens: Int = 0,
        val seconds: Int = 0,
    ) : TimelineEntry
}

/** Why a run ended, for the user. */
fun AgentEnd.inWords(): String =
    when (this) {
        AgentEnd.FINISHED -> "Finished"
        AgentEnd.STEP_LIMIT -> "Stopped at the step limit"
        AgentEnd.TOKEN_LIMIT -> "Stopped at the token limit"
        AgentEnd.TIME_LIMIT -> "Stopped at the time limit"
        AgentEnd.STUCK -> "Gave up"
        AgentEnd.FAILED -> "Could not reach the model"
        AgentEnd.STOPPED -> "Stopped by you"
    }

/**
 * One run of the assistant, kept with the program so that a failure can be looked at later.
 * It holds what was asked, every step and why it ended, and never the API key.
 */
@Serializable
data class RunRecord(
    val model: String,
    val entries: List<TimelineEntry>,
)

private const val MAX_DETAIL = 4000
private const val MAX_ENTRIES = 60

private fun String.clip(limit: Int = MAX_DETAIL) = if (length <= limit) this else take(limit) + "\n... (${length - limit} more characters not kept)"

/** The record cut down to what is worth keeping: long texts shortened, and of a very long run the start and the end. */
fun RunRecord.bounded(): RunRecord {
    val clipped =
        entries.map {
            when (it) {
                is TimelineEntry.Request -> it.copy(text = it.text.clip())
                is TimelineEntry.Reasoning -> it.copy(text = it.text.clip())
                is TimelineEntry.Said -> it.copy(text = it.text.clip())
                is TimelineEntry.Tool -> it.copy(detail = it.detail.clip(), error = it.error?.clip(600))
                is TimelineEntry.Note -> it.copy(text = it.text.clip(600), detail = it.detail.clip())
                is TimelineEntry.Ended -> it.copy(message = it.message.clip(1000))
            }
        }
    if (clipped.size <= MAX_ENTRIES) return copy(entries = clipped)
    val left = clipped.size - MAX_ENTRIES + 1
    return copy(entries = clipped.take(MAX_ENTRIES / 2) + TimelineEntry.Note("$left steps in between were not kept.") + clipped.takeLast(MAX_ENTRIES / 2 - 1))
}

private fun KeptFrame.asText(): String {
    val columns = toColumns()
    return (0 until DISPLAY_ROWS).joinToString("\n") { y -> columns.joinToString("") { if (it ushr y and 1 != 0) "#" else "." } }
}

/** The runs as text for pasting into a bug report. */
fun List<RunRecord>.asText(programSource: String): String =
    buildString {
        this@asText.forEachIndexed { index, run ->
            appendLine("=== Run ${index + 1}, model ${run.model} ===")
            run.entries.forEach { entry ->
                when (entry) {
                    is TimelineEntry.Request -> appendLine("USER (${entry.kind.name.lowercase()}): ${entry.text}")
                    is TimelineEntry.Reasoning -> appendLine("MODEL THOUGHT: ${entry.text}")
                    is TimelineEntry.Said -> appendLine("MODEL: ${entry.text}")
                    is TimelineEntry.Note -> {
                        appendLine("APP: ${entry.text}")
                        if (entry.detail.isNotEmpty()) appendLine(entry.detail.prependIndent("    "))
                    }
                    is TimelineEntry.Tool -> {
                        appendLine("TOOL ${entry.tool}: ${entry.title}")
                        if (entry.detail.isNotEmpty()) appendLine(entry.detail.prependIndent("    "))
                        entry.error?.let { appendLine("  ERROR: $it") }
                        entry.check?.let { check ->
                            appendLine("  CHECK: " + check.lines.joinToString(" "))
                            check.hints.forEach { appendLine("  HINT: $it") }
                            check.frames.forEach { appendLine("  t = ${it.timeMillis} ms\n" + it.asText().prependIndent("    ")) }
                        }
                    }
                    is TimelineEntry.Ended ->
                        appendLine(
                            "END ${entry.end}: ${entry.message} (${if (entry.passed) "program works" else "program does not work"}, " +
                                "${entry.steps} steps, ${entry.inputTokens} + ${entry.outputTokens} tokens, ${entry.seconds} s)",
                        )
                }
            }
            appendLine()
        }
        appendLine("=== Program now ===")
        appendLine(programSource.trimEnd())
    }
