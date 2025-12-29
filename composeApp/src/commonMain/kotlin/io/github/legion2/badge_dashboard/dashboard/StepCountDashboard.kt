package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.Message
import io.github.legion2.badge_dashboard.data.renderToFullScreenBitMap
import io.github.legion2.badge_dashboard.sensors.StepCountSensor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class StepCountDashboard(
    private val stepCountSensor: StepCountSensor,
) : Dashboard {
    override val name: String = "dashboardStepCount"
    override val displayName: String = "Step Counter"

    override val content: Flow<FullScreenBitMap> =
        stepCountSensor.getStepCount().map { steps ->
            listOf(Message.Segment.Text(steps.toString())).renderToFullScreenBitMap()
        }
}
