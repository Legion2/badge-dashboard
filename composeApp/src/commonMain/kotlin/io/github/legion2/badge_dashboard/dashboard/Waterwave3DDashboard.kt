package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.render.Renderer
import io.github.legion2.badge_dashboard.render.renderToBitMap
import io.github.legion2.badge_dashboard.sensors.OrientationSensor
import io.github.legion2.badge_dashboard.sensors.StepCountSensor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

class Waterwave3DDashboard(
    private val stepCountSensor: StepCountSensor,
    private val orientationSensor: OrientationSensor,
) : Dashboard {
    override val name: String = "dashboard3DWaterwave"
    override val displayName: String = "3D Waterwave"

    override val content: Flow<FullScreenBitMap> =
        combine(
            stepCountSensor.getStepCount(),
            orientationSensor.orientationFlow,
        ) { s, (a, b, c) ->
            val renderer = Renderer()
            renderer.drawWaterwave(a.toDouble(), b.toDouble(), c.toDouble())
            renderer.renderToBitMap(downsample = true)
        }
}
