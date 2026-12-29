package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** The largest program the badge keeps. */
const val PROGRAM_MAX_BYTES = 2048

private const val PACKET_BYTES = 17
private const val CHUNK_BYTES = 16
private const val BEGIN = 0xD0
private const val DATA = 0xE0

/**
 * What the badge does with the program it was sent, as the digit in its report. The same numbers are used
 * by the upload, which waits for them, and by [badgeShows], which says what the badge shows.
 */
internal const val STAGE_NONE = 0
internal const val STAGE_RECEIVING = 1
internal const val STAGE_WAITING = 2
internal const val STAGE_RUNNING = 3
internal const val STAGE_REJECTED = 4
internal const val STAGE_TRAPPED = 5
internal const val STAGE_OUT_OF_FUEL = 6
internal const val STAGE_FAILED = 7

/** The two things the upload needs from a connected badge. */
interface ProgramLink {
    /** Writes one packet of 17 bytes to the badge. */
    suspend fun write(packet: ByteArray)

    /** The badge's Software Revision String, where firmware that takes programs reports on them. Null if it cannot be read. */
    suspend fun readReport(): String?
}

sealed interface UploadResult {
    /** The badge has checked the program and is playing it. */
    data object Running : UploadResult

    /** [message] says what went wrong, in words for the user. */
    data class Failed(
        val message: String,
    ) : UploadResult
}

/** The report of the badge: `P1`, a digit for the stage, the bytes received and the checksum in hex. */
internal data class ProgramReportLine(
    val stage: Int,
    val received: Int,
    val crc: UInt,
)

internal fun parseProgramReport(text: String?): ProgramReportLine? {
    if (text == null || text.length < 15 || !text.startsWith("P1")) return null
    val stage = text[2].digitToIntOrNull() ?: return null
    val received = text.substring(3, 7).toIntOrNull(16) ?: return null
    val crc = text.substring(7, 15).toUIntOrNull(16) ?: return null
    return ProgramReportLine(stage, received, crc)
}

/** CRC-32 as zlib computes it. */
fun crc32(data: ByteArray): UInt {
    var crc = 0xFFFFFFFFu
    for (byte in data) {
        crc = crc xor (byte.toUInt() and 0xFFu)
        repeat(8) { crc = (crc shr 1) xor (0xEDB88320u and (0u - (crc and 1u))) }
    }
    return crc.inv()
}

private fun UInt.littleEndian() = ByteArray(4) { (this shr (8 * it)).toByte() }

internal fun beginPacket(wasm: ByteArray): ByteArray =
    (byteArrayOf(BEGIN.toByte()) + wasm.size.toUInt().littleEndian() + crc32(wasm).littleEndian()).copyOf(PACKET_BYTES)

internal fun dataPacket(
    wasm: ByteArray,
    offset: Int,
): ByteArray =
    byteArrayOf((DATA or (offset / CHUNK_BYTES and 0x1F)).toByte()) +
        wasm.copyOfRange(offset, minOf(offset + CHUNK_BYTES, wasm.size)).copyOf(CHUNK_BYTES)

private const val OLD_FIRMWARE = "This badge cannot receive programs yet. Update its firmware and try again."
private const val NO_ANSWER = "The badge stopped answering. Keep it close and try again."

/**
 * Sends [wasm] to the badge, which stores it, checks it and plays it, and waits for what the badge makes of it.
 * Nothing else may be written to the badge meanwhile.
 *
 * @param pace the pause after each packet, so that none overtakes the erasing of the badge's flash
 * @param patience how long to wait for the badge to start the program
 */
suspend fun uploadProgram(
    wasm: ByteArray,
    link: ProgramLink,
    pace: Duration = 15.milliseconds,
    patience: Duration = 6000.milliseconds,
    onProgress: (Float) -> Unit = {},
): UploadResult {
    if (wasm.isEmpty()) return UploadResult.Failed("There is no program to send.")
    if (wasm.size > PROGRAM_MAX_BYTES) {
        return UploadResult.Failed("At ${wasm.size} bytes the program is larger than the $PROGRAM_MAX_BYTES bytes the badge keeps.")
    }
    // Firmware without programs answers "N/A" here, and would take the packets for nothing
    parseProgramReport(link.readReport()) ?: return UploadResult.Failed(OLD_FIRMWARE)

    val crc = crc32(wasm)
    link.write(beginPacket(wasm))
    delay(pace * 4)

    var offset = 0
    var resumes = 0
    while (true) {
        while (offset < wasm.size) {
            link.write(dataPacket(wasm, offset))
            offset += CHUNK_BYTES
            onProgress(minOf(offset, wasm.size).toFloat() / wasm.size)
            delay(pace)
        }
        val report = parseProgramReport(link.readReport()) ?: return UploadResult.Failed(NO_ANSWER)
        if (report.stage != STAGE_RECEIVING) break
        // A packet was lost, and the badge skipped those after it: go on from what it has
        if (++resumes > 5 || report.received >= wasm.size || report.received % CHUNK_BYTES != 0) {
            return UploadResult.Failed("The program did not arrive completely. Keep the badge close and try again.")
        }
        offset = report.received
    }

    val step = 250.milliseconds
    var waited = Duration.ZERO
    while (true) {
        val report = parseProgramReport(link.readReport()) ?: return UploadResult.Failed(NO_ANSWER)
        when {
            report.stage == STAGE_FAILED -> return UploadResult.Failed("The program arrived damaged or could not be stored. Try again.")
            report.crc != crc -> return UploadResult.Failed("The badge holds another program than the one sent. Try again.")
            report.stage == STAGE_RUNNING -> return UploadResult.Running
            report.stage == STAGE_REJECTED ->
                return UploadResult.Failed("The badge rejected the program: it does not fit its memory or uses something it does not support.")
            report.stage == STAGE_TRAPPED -> return UploadResult.Failed("The program failed on the badge while drawing a frame.")
            report.stage == STAGE_OUT_OF_FUEL -> return UploadResult.Failed("The program ran out of fuel on the badge.")
            report.stage != STAGE_WAITING -> return UploadResult.Failed("The badge did not keep the program. Try again.")
            waited >= patience -> return UploadResult.Failed("The badge has the program but did not start it. Press its button to switch to it.")
        }
        delay(step)
        waited += step
    }
}
