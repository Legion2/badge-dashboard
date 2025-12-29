package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.intervalFlow
import io.github.legion2.badge_dashboard.render.MandelbrotRenderer
import io.github.legion2.badge_dashboard.render.inverted
import io.github.legion2.badge_dashboard.render.renderToBitMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlin.time.Duration.Companion.milliseconds

class MandelbrotZoomDashboard : Dashboard {
    override val name: String = "mandelBreadSetZoom"
    override val displayName: String = "Mandelbrot Zoom"

    override val content: Flow<FullScreenBitMap> =
        intervalFlow(25.milliseconds)
            .runningFold(0) { acc, _ -> acc + 1 }
            .map { counter ->
                val zoomLoop = counter % 1000
                val renderer = MandelbrotRenderer()
                renderer
                    .drawMandelbrotSet(
                        maxIterations = 200 + zoomLoop / 100,
                        centerX = -1.401455,
                        centerY = 0.0,
                        zoom = zoomLoop.toDouble(),
                    ).inverted()
                    .renderToBitMap()
            }
}
