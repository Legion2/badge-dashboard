package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.Message
import io.github.legion2.badge_dashboard.data.intervalFlow
import io.github.legion2.badge_dashboard.data.renderToFullScreenBitMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

class TimeDashboard(
    clock: Clock,
) : Dashboard {
    override val name: String = "dashboardTime"
    override val displayName: String = "Clock"

    override val content: Flow<FullScreenBitMap> =
        intervalFlow(25.milliseconds)
            .map {
                val time =
                    clock
                        .now()
                        .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
                        .time
                LocalTime(time.hour, time.minute).toString()
            }.distinctUntilChanged()
            .map { truncatedTime ->
                listOf(Message.Segment.Text(truncatedTime)).renderToFullScreenBitMap()
            }
}
