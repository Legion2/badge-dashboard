package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.intervalFlow
import io.github.legion2.badge_dashboard.render.Point3D
import io.github.legion2.badge_dashboard.render.Renderer
import io.github.legion2.badge_dashboard.render.renderToBitMap
import io.github.legion2.badge_dashboard.sensors.OrientationSensor
import io.github.legion2.badge_dashboard.sensors.StepCountSensor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.runningFold
import kotlin.time.Duration.Companion.milliseconds

class Cube3DDashboard(
    private val stepCountSensor: StepCountSensor,
    private val orientationSensor: OrientationSensor,
) : Dashboard {
    override val name: String = "dashboard3DCube"
    override val displayName: String = "3D Cube"

    private val sharedCounter =
        intervalFlow(25.milliseconds)
            .runningFold(0) { acc, _ -> acc + 1 }

    override val content: Flow<FullScreenBitMap> =
        combine(
            stepCountSensor.getStepCount(),
            orientationSensor.orientationFlow,
            sharedCounter,
        ) { s, (a, b, c), counter ->
            val renderer = Renderer()
            val zoomFactor = 1.25 + 0.25 * kotlin.math.sin(counter * 0.05)
            renderer.drawCube(
                center = Point3D(0.0, 0.0, 0.0),
                size = 12.0 * 2,
                rotationX = a.toDouble(),
                rotationY = b.toDouble(),
                rotationZ = c.toDouble(),
                zoom = zoomFactor,
            )
            renderer.renderToBitMap(downsample = true)
        }
}
