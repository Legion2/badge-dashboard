package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.intervalFlow
import io.github.legion2.badge_dashboard.render.Renderer
import io.github.legion2.badge_dashboard.render.drawBouncingBall
import io.github.legion2.badge_dashboard.render.renderToBitMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlin.time.Duration.Companion.milliseconds

class BouncingBallDashboard : Dashboard {
    override val name: String = "dashboardBouncingBall"
    override val displayName: String = "Bouncing Ball"

    override val content: Flow<FullScreenBitMap> =
        intervalFlow(25.milliseconds)
            .runningFold(0) { acc, _ -> acc + 1 }
            .map { counter ->
                val renderer = Renderer()
                renderer.drawBouncingBall(counter)
                renderer.renderToBitMap(true)
            }
}
