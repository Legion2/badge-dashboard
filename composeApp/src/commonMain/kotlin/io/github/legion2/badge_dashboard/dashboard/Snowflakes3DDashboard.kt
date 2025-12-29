package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.intervalFlow
import io.github.legion2.badge_dashboard.render.Renderer
import io.github.legion2.badge_dashboard.render.renderToBitMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

class Snowflakes3DDashboard : Dashboard {
    override val name: String = "dashboard3DSnowflakes"
    override val displayName: String = "3D Snowflakes"

    override val content: Flow<FullScreenBitMap> =
        intervalFlow(100.milliseconds)
            .map { Clock.System.now().toEpochMilliseconds() }
            .map { time ->
                val renderer = Renderer()
                renderer.drawSnowflakes(((time / 10) % 10000).toInt())
                renderer.renderToBitMap()
            }
}
