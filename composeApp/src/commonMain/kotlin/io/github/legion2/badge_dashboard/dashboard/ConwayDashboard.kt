package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.intervalFlow
import io.github.legion2.badge_dashboard.render.Renderer
import io.github.legion2.badge_dashboard.render.initGameOfLifeRandom
import io.github.legion2.badge_dashboard.render.renderToBitMap
import io.github.legion2.badge_dashboard.render.simulateGameOfLife
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlin.time.Duration.Companion.milliseconds

class ConwayDashboard : Dashboard {
    override val name: String = "dashboardConway"
    override val displayName: String = "Conway's Life"

    override val content: Flow<FullScreenBitMap> =
        flow {
            val renderer =
                Renderer(
                    width = 44,
                    height = 11,
                )
            var step = 0
            emitAll(
                intervalFlow(25.milliseconds)
                    .runningFold(0) { acc, _ -> acc + 1 }
                    .map { counter ->
                        if (step == 0) {
                            renderer.initGameOfLifeRandom()
                        }
                        step = (step + 1) % 100
                        renderer.simulateGameOfLife()
                        renderer.renderToBitMap()
                    },
            )
        }
}
