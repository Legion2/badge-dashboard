package io.github.legion2.badge_dashboard.data

import io.github.legion2.badge_dashboard.dashboard.BadgeProgramDashboard
import io.github.legion2.badge_dashboard.dashboard.BouncingBallDashboard
import io.github.legion2.badge_dashboard.dashboard.ConwayDashboard
import io.github.legion2.badge_dashboard.dashboard.Cube3DDashboard
import io.github.legion2.badge_dashboard.dashboard.Dashboard
import io.github.legion2.badge_dashboard.dashboard.ExpandingCircleDashboard
import io.github.legion2.badge_dashboard.dashboard.GitHubFollowersDashboard
import io.github.legion2.badge_dashboard.dashboard.GitHubStarsDashboard
import io.github.legion2.badge_dashboard.dashboard.GrafanaDashboard
import io.github.legion2.badge_dashboard.dashboard.MandelbrotZoomDashboard
import io.github.legion2.badge_dashboard.dashboard.SineWaveDashboard
import io.github.legion2.badge_dashboard.dashboard.Snowflakes3DDashboard
import io.github.legion2.badge_dashboard.dashboard.SpectrumDashboard
import io.github.legion2.badge_dashboard.dashboard.StepCountDashboard
import io.github.legion2.badge_dashboard.dashboard.TetrisDashboard
import io.github.legion2.badge_dashboard.dashboard.TimeDashboard
import io.github.legion2.badge_dashboard.dashboard.Waterwave3DDashboard
import io.github.legion2.badge_dashboard.sensors.OrientationSensor
import io.github.legion2.badge_dashboard.sensors.StepCountSensor
import io.github.legion2.badge_dashboard.wasm.ExamplePrograms
import io.github.legion2.badge_dashboard.wasm.decodeProgram
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val githubUserConfigKey = "github_user"
private const val dashboardSelectionOverrideConfigKey = "dashboard_selection_override"
private const val grafanaPanelUrlConfigKey = "grafana_panel_url"
private const val grafanaPanelNameConfigKey = "grafana_panel_name"
private const val badgeProgramConfigKey = "badge_program"

class DashboardManager : KoinComponent {
    private val coroutineScope: CoroutineScope by inject()
    private val orientationSensor: OrientationSensor by inject()
    private val stepCountSensor: StepCountSensor by inject()
    private val audioInput: AudioInput by inject()
    private val config: PersistentConfig by inject()

    val githubUser = config.getConfigAsFlow(githubUserConfigKey).map { it.orEmpty() }
    val dashboardSelectionOverride = config.getConfigAsFlow(dashboardSelectionOverrideConfigKey)
    val grafanaPanelUrl = config.getConfigAsFlow(grafanaPanelUrlConfigKey).map { it.orEmpty() }
    val grafanaPanelName = config.getConfigAsFlow(grafanaPanelNameConfigKey).map { it.orEmpty() }

    /** The WebAssembly module to simulate, as Base64 text. */
    val badgeProgram = config.getConfigAsFlow(badgeProgramConfigKey).map { it.orEmpty() }

    suspend fun setGitHubUser(user: String) {
        config.setConfig(githubUserConfigKey, user)
    }

    suspend fun setDashboardSelectionOverride(dashboard: String?) {
        if (dashboard == null) {
            config.unsetConfig(dashboardSelectionOverrideConfigKey)
        } else {
            config.setConfig(dashboardSelectionOverrideConfigKey, dashboard)
        }
    }

    suspend fun setGrafanaPanelUrl(url: String) {
        config.setConfig(grafanaPanelUrlConfigKey, url)
    }

    suspend fun setGrafanaPanelName(name: String) {
        config.setConfig(grafanaPanelNameConfigKey, name)
    }

    suspend fun setBadgeProgram(program: String) {
        config.setConfig(badgeProgramConfigKey, program)
    }

    private val httpClient =
        HttpClient {
            install(ContentNegotiation) {
                json()
            }
            expectSuccess = true
        }

    /**
     * Creates instances of all available dashboards.
     * In the future, this can be replaced with dependency injection.
     */
    private fun createDashboardInstances(): List<Dashboard> =
        listOf(
            TimeDashboard(Clock.System),
            StepCountDashboard(stepCountSensor),
            BouncingBallDashboard(),
            GitHubStarsDashboard(config, httpClient, coroutineScope),
            GrafanaDashboard(config),
            Cube3DDashboard(stepCountSensor, orientationSensor),
            Waterwave3DDashboard(stepCountSensor, orientationSensor),
            TetrisDashboard(orientationSensor),
            Snowflakes3DDashboard(),
            ExpandingCircleDashboard(),
            SineWaveDashboard(),
            MandelbrotZoomDashboard(),
            GitHubFollowersDashboard(config, httpClient, coroutineScope),
            ConwayDashboard(),
            SpectrumDashboard(audioInput),
            BadgeProgramDashboard(badgeProgram.map { decodeProgram(it) ?: ExamplePrograms.ripple }),
        )

    val dashboards: Map<String, Flow<FullScreenBitMap>> =
        buildMap {
            createDashboardInstances().forEach { dashboard ->
                put(dashboard.name, dashboard.content)
            }
        }

    val dashboardDisplayNames: Map<String, String> =
        createDashboardInstances().associate { dashboard ->
            dashboard.name to dashboard.displayName
        }

    /**
     * Cycles through the different dashboards.
     * Each dashboard is present for 5 seconds.
     */
    val changeEverySeconds = 10
    val activeDashboardName: Flow<String> =
        dashboardSelectionOverride
            .flatMapLatest { override ->
                if (override != null) {
                    flowOf(override)
                } else {
                    intervalFlow(100.milliseconds)
                        .map { Clock.System.now().toEpochMilliseconds() }
                        .map {
                            it / (changeEverySeconds * 1000)
                        }.map { counter ->
                            val index = counter.toInt() % dashboards.size
                            dashboards.keys.toList()[index]
                        }
                }
            }.distinctUntilChanged()

    val dashboard: Flow<FullScreenBitMap> =
        activeDashboardName
            .flatMapLatest { dashboardName ->
                dashboards[dashboardName] ?: flowOf(
                    listOf(Message.Segment.Text("No Dashboard")).renderToFullScreenBitMap(),
                )
            }.stateIn(
                scope = coroutineScope,
                started = SharingStarted.WhileSubscribed(5.seconds),
                initialValue = listOf(Message.Segment.Text("Loading...")).renderToFullScreenBitMap(),
            )
}
