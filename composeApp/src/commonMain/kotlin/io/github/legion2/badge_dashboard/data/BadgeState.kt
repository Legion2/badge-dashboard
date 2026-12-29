package io.github.legion2.badge_dashboard.data

import kotlinx.serialization.Serializable

/** What a badge last said about the program it keeps, read from its Software Revision String. */
sealed interface BadgeReport {
    /** Not asked yet. */
    data object NotRead : BadgeReport

    /** The firmware of this badge does not report on programs: it is older than the program upload. */
    data object Unsupported : BadgeReport

    /** The badge did not answer the last time it was asked. */
    data object Unanswered : BadgeReport

    /** The stage the stored program is in, see [uploadProgram], and the checksum of that program. */
    data class Line(
        val stage: Int,
        val crc: UInt,
    ) : BadgeReport
}

/** The program this app last sent to a badge, as the badge confirmed it. */
@Serializable
data class SentProgram(
    val programId: String,
    val name: String,
    /** CRC-32 of the module, as eight hex digits. */
    val crc: String,
)

/** The program a badge keeps, as far as this app can tell which one it is. */
data class ProgramOnBadge(
    /** The program of the library it is, or null if it is none this app knows. */
    val id: String?,
    val name: String?,
    val crc: UInt,
)

/** Everything known about a badge at one moment. Nothing in here is assumed from what the user pressed last. */
data class BadgeFacts(
    /** A badge is selected in the settings. */
    val chosen: Boolean,
    /** The selected badge is connected and can be written to. */
    val connected: Boolean,
    /** A frame went out to the badge within the last two seconds, which is how long the badge shows a frame. */
    val framesGoing: Boolean,
    /** The dashboard whose frames go out. */
    val dashboard: String,
    /** The name of the program the dashboard plays, if it is the one that plays a program. */
    val dashboardProgram: String?,
    val report: BadgeReport,
    val sent: SentProgram?,
    val library: List<KnownProgram>,
)

/** What the badge shows, in the cases the user has to tell apart. */
sealed interface BadgeShows {
    data object NoBadgeChosen : BadgeShows

    data object NotConnected : BadgeShows

    /**
     * The badge shows frames this app sends over Bluetooth.
     *
     * @property dashboard the dashboard the frames come from
     * @property program the program that dashboard plays in the app, if any
     * @property kept the program the badge keeps and goes back to when the frames stop
     */
    data class Streaming(
        val dashboard: String,
        val program: String?,
        val kept: ProgramOnBadge?,
    ) : BadgeShows

    /** The badge runs [program] itself, by its own report. */
    data class Running(
        val program: ProgramOnBadge,
    ) : BadgeShows

    /** The badge keeps [program] but it failed there or is not being played. [why] says which. */
    data class NotRunning(
        val program: ProgramOnBadge,
        val why: String,
    ) : BadgeShows

    /** Connected, no frames going, and the badge keeps no program of the user. */
    data object NoProgram : BadgeShows

    /** Connected and no frames going, but the badge does not say what it does. [why] says why not. */
    data class CannotTell(
        val why: String,
    ) : BadgeShows
}

private const val STAGE_NONE = 0
private const val STAGE_RECEIVING = 1
private const val STAGE_WAITING = 2
private const val STAGE_RUNNING = 3
private const val STAGE_REJECTED = 4
private const val STAGE_TRAPPED = 5
private const val STAGE_OUT_OF_FUEL = 6

@OptIn(ExperimentalStdlibApi::class)
internal fun UInt.asCrcText(): String = toHexString().padStart(8, '0')

private fun identify(
    crc: UInt,
    facts: BadgeFacts,
): ProgramOnBadge {
    val sent = facts.sent?.takeIf { it.crc.toUIntOrNull(16) == crc }
    // The program as it is now comes first, then the version that was sent, which may have been changed since
    val now = facts.library.firstOrNull { it.crc == crc && (sent == null || it.id == sent.programId) } ?: facts.library.firstOrNull { it.crc == crc }
    return when {
        now != null -> ProgramOnBadge(now.id, now.name, crc)
        sent != null -> ProgramOnBadge(sent.programId, facts.library.firstOrNull { it.id == sent.programId }?.name ?: sent.name, crc)
        else -> ProgramOnBadge(null, null, crc)
    }
}

/** Works out what the badge shows from what is known. The frames going out count before the badge's report, because the badge shows a frame it is sent instead of its program. */
fun badgeShows(facts: BadgeFacts): BadgeShows {
    if (!facts.chosen) return BadgeShows.NoBadgeChosen
    if (!facts.connected) return BadgeShows.NotConnected
    val line = facts.report as? BadgeReport.Line
    val kept = line?.takeIf { it.stage >= STAGE_WAITING }?.let { identify(it.crc, facts) }
    if (facts.framesGoing) return BadgeShows.Streaming(facts.dashboard, facts.dashboardProgram, kept)
    return when (val report = facts.report) {
        BadgeReport.NotRead -> BadgeShows.CannotTell("The badge has not been asked yet.")
        BadgeReport.Unsupported -> BadgeShows.CannotTell("This badge's firmware does not report on programs, so the app cannot tell what it shows.")
        BadgeReport.Unanswered -> BadgeShows.CannotTell("The badge did not answer when asked what it runs.")
        is BadgeReport.Line ->
            when (report.stage) {
                STAGE_NONE -> BadgeShows.NoProgram
                STAGE_RECEIVING -> BadgeShows.CannotTell("The badge is receiving a program.")
                STAGE_RUNNING -> BadgeShows.Running(checkNotNull(kept))
                STAGE_WAITING -> BadgeShows.NotRunning(checkNotNull(kept), "The badge keeps it but has not played it since it arrived. Its button switches to it.")
                STAGE_REJECTED -> BadgeShows.NotRunning(checkNotNull(kept), "The badge rejected it: it does not fit its memory or uses something it does not support.")
                STAGE_TRAPPED -> BadgeShows.NotRunning(checkNotNull(kept), "It failed on the badge while drawing a frame.")
                STAGE_OUT_OF_FUEL -> BadgeShows.NotRunning(checkNotNull(kept), "It ran out of fuel on the badge.")
                else -> BadgeShows.CannotTell("The last program sent did not arrive whole.")
            }
    }
}

/** The program the badge keeps, whether it is on its display or waits behind a stream. */
val BadgeShows.kept: ProgramOnBadge?
    get() =
        when (this) {
            is BadgeShows.Streaming -> kept
            is BadgeShows.Running -> program
            is BadgeShows.NotRunning -> program
            else -> null
        }

private fun ProgramOnBadge.named() = name?.let { "\"$it\"" } ?: "a program this app did not send"

/** The state in two or three words, the same wherever it is shown. */
fun BadgeShows.title(): String =
    when (this) {
        BadgeShows.NoBadgeChosen -> "No badge selected"
        BadgeShows.NotConnected -> "Not connected"
        is BadgeShows.Streaming -> "Streaming from this app"
        is BadgeShows.Running -> "Running on the badge"
        is BadgeShows.NotRunning -> "Not running on the badge"
        BadgeShows.NoProgram -> "No program on the badge"
        is BadgeShows.CannotTell -> "Connected, state unknown"
    }

/** What that means, with the name of the program. */
fun BadgeShows.detail(): String =
    when (this) {
        BadgeShows.NoBadgeChosen -> "Select your badge in the settings of the Dashboard tab."
        BadgeShows.NotConnected -> "The badge is out of reach or switched off. What it shows cannot be known from here."
        is BadgeShows.Streaming ->
            (if (program != null) "The badge shows \"$program\" as frames sent by the \"$dashboard\" dashboard" else "The badge shows the \"$dashboard\" dashboard as frames sent") +
                " over Bluetooth, which can skip frames." +
                (kept?.let { " Its own program, ${it.named()}, waits until the stream stops." }.orEmpty())
        is BadgeShows.Running ->
            "The badge runs ${program.named()} itself, without this app. If someone switched animations with its button, the app cannot see that."
        is BadgeShows.NotRunning -> "${program.named().replaceFirstChar { it.uppercase() }}: $why"
        BadgeShows.NoProgram -> "The badge keeps no program of yours and plays its built-in animations. No frames are being sent."
        is BadgeShows.CannotTell -> why + " No frames are being sent."
    }

/** How the program the badge keeps relates to the one that is open in the editor. */
enum class Relation {
    /** The badge keeps exactly what is in the editor. */
    THIS_VERSION,

    /** The badge keeps this program as it was sent, and the editor has changed since. */
    OTHER_VERSION,

    OTHER_PROGRAM,

    /** The badge keeps nothing, or it cannot be asked. */
    NOTHING,
}

fun relation(
    kept: ProgramOnBadge?,
    openId: String,
    openCrc: UInt?,
): Relation =
    when {
        kept == null -> Relation.NOTHING
        openCrc != null && kept.crc == openCrc -> Relation.THIS_VERSION
        kept.id == openId -> Relation.OTHER_VERSION
        else -> Relation.OTHER_PROGRAM
    }
