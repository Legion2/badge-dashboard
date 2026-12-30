package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.Message
import io.github.legion2.badge_dashboard.data.renderToFullScreenBitMap
import io.github.legion2.badge_dashboard.wasm.BadgeProgram
import io.github.legion2.badge_dashboard.wasm.LoadResult
import io.github.legion2.badge_dashboard.wasm.ProgramStatus
import io.github.legion2.badge_dashboard.wasm.badgePeriodMillis
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Two bytes per column with row 0 in the lowest bit, which is also how the badge keeps a frame. */
private fun IntArray.toBitMap() = FullScreenBitMap(UByteArray(size * 2) { (this[it / 2] ushr (8 * (it % 2))).toUByte() })

private fun ProgramStatus.toBitMap() =
    listOf(
        Message.Segment.Text(
            when (this) {
                ProgramStatus.OK -> "OK"
                ProgramStatus.REJECTED -> "REJECT"
                ProgramStatus.TRAPPED -> "TRAP"
                ProgramStatus.OUT_OF_FUEL -> "NO FUEL"
            },
        ),
    ).renderToFullScreenBitMap()

/** Plays a program as the badge would, at the speed the badge would, and ends on its status if it fails. */
fun simulateOnBadge(wasm: ByteArray): Flow<FullScreenBitMap> =
    flow {
        when (val result = BadgeProgram.load(wasm, seed = Random.nextInt() or 1)) {
            is LoadResult.Failed -> emit(result.status.toBitMap())
            is LoadResult.Loaded -> {
                // The badge draws a frame every 50 ms, or later after a slow one. The times given to the program
                // are those, and not the moments this device gets round to it, so the steps look as on the badge.
                val started = TimeSource.Monotonic.markNow()
                var time = 0.0
                while (true) {
                    val frame = result.program.frame(time.toInt())
                    val columns = frame.columns
                    if (columns == null) {
                        emit(frame.status.toBitMap())
                        break
                    }
                    emit(columns.toBitMap())
                    time += frame.badgePeriodMillis
                    delay(time.milliseconds - started.elapsedNow())
                }
            }
        }
    }

/** The name of the dashboard that plays a badge program in the app and streams its frames. */
const val BADGE_PROGRAM_DASHBOARD = "dashboardBadgeProgram"

/**
 * Simulates a WebAssembly program written for the badge firmware, to try it before it goes on a badge.
 */
class BadgeProgramDashboard(
    program: Flow<ByteArray>,
) : Dashboard {
    override val name: String = BADGE_PROGRAM_DASHBOARD
    override val displayName: String = "Badge Program"

    override val content: Flow<FullScreenBitMap> =
        program
            .distinctUntilChanged { old, new -> old.contentEquals(new) }
            .flatMapLatest { simulateOnBadge(it) }
}
