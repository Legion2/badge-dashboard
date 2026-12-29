package io.github.legion2.badge_dashboard.wasm

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

// Fitted to six programs timed on a badge, where it is within 15 %
private const val MICROS_PER_INSTRUCTION = 0.47
private const val MICROS_PER_CHARGE = 3.3
private const val MICROS_PER_HOST_CALL = 15.0

const val BADGE_FRAME_MILLIS = 50.0

// Largest module that loaded into the badge's RAM: with mostly calls, and with mostly arithmetic
private const val FITS_ALWAYS_BYTES = 281
private const val FITS_NEVER_BYTES = 594

/** How long the badge takes for this frame, estimated from what the frame did. */
val Frame.badgeMillis: Double
    get() = (instructions * MICROS_PER_INSTRUCTION + charges * MICROS_PER_CHARGE + hostCalls * MICROS_PER_HOST_CALL) / 1000

/** Time from one frame to the next on the badge, which pauses after a slow frame for as long as it took. */
val Frame.badgePeriodMillis: Double
    get() = maxOf(BADGE_FRAME_MILLIS, 2 * badgeMillis)

enum class RamFit { FITS, MAY_NOT_FIT, TOO_LARGE }

/**
 * What to expect from a program on the badge.
 *
 * @property failedAtMillis when the program failed, or null if it ran through
 * @property slowestFrameMillis estimated time of the slowest frame on the badge
 * @property framesPerSecond the frame rate the slowest frame allows
 */
data class ProgramReport(
    val status: ProgramStatus,
    val message: String?,
    val failedAtMillis: Int?,
    val moduleBytes: Int,
    val ramFit: RamFit,
    val highestGas: Int,
    val slowestFrameMillis: Double,
    val framesPerSecond: Double,
)

private fun ramFit(bytes: Int) =
    when {
        bytes <= FITS_ALWAYS_BYTES -> RamFit.FITS
        bytes <= FITS_NEVER_BYTES -> RamFit.MAY_NOT_FIT
        else -> RamFit.TOO_LARGE
    }

/** The frames of a program at the times the badge would draw them, ending with the one that failed. */
fun BadgeProgram.frames(): Sequence<Pair<Int, Frame>> =
    generateSequence(0.0 to frame(0)) { (time, frame) ->
        if (frame.status != ProgramStatus.OK) {
            null
        } else {
            (time + frame.badgePeriodMillis).let { it to frame(it.toInt()) }
        }
    }.map { (time, frame) -> time.toInt() to frame }

/** Loads [wasm] and plays it for [durationMillis] of badge time. */
fun checkProgram(
    wasm: ByteArray,
    durationMillis: Int = 5000,
): ProgramReport =
    when (val result = BadgeProgram.load(wasm)) {
        is LoadResult.Failed ->
            ProgramReport(result.status, result.message, 0, wasm.size, ramFit(wasm.size), 0, 0.0, 0.0)
        is LoadResult.Loaded -> {
            val frames = result.program.frames().takeWhile { (time, _) -> time <= durationMillis }.toList()
            val (lastTime, last) = frames.last()
            val slowest = frames.maxOf { (_, frame) -> frame.badgeMillis }
            ProgramReport(
                status = last.status,
                message = last.message,
                failedAtMillis = lastTime.takeIf { last.status != ProgramStatus.OK },
                moduleBytes = wasm.size,
                ramFit = ramFit(wasm.size),
                highestGas = frames.maxOf { (_, frame) -> frame.gas },
                slowestFrameMillis = slowest,
                framesPerSecond = 1000 / maxOf(BADGE_FRAME_MILLIS, 2 * slowest),
            )
        }
    }

/** A module as text, for pasting: Base64, line breaks allowed. Null if [text] is not that. */
@OptIn(ExperimentalEncodingApi::class)
fun decodeProgram(text: String): ByteArray? =
    try {
        Base64.decode(text.filterNot { it.isWhitespace() }).takeIf { it.isNotEmpty() }
    } catch (_: IllegalArgumentException) {
        null
    }

@OptIn(ExperimentalEncodingApi::class)
fun encodeProgram(wasm: ByteArray): String = Base64.encode(wasm)
