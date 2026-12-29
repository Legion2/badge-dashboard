package io.github.legion2.badge_dashboard

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import dev.bluefalcon.core.BlueFalconEngine
import dev.bluefalcon.core.BluetoothPeripheralState
import dev.bluefalcon.core.CharacteristicWriteType
import dev.bluefalcon.core.ConnectionStateUpdate
import dev.bluefalcon.core.ServiceDiscoveryPhase
import dev.bluefalcon.core.ServiceDiscoveryUpdate
import io.github.legion2.badge_dashboard.data.AudioInput
import io.github.legion2.badge_dashboard.data.BLE
import io.github.legion2.badge_dashboard.data.CHARACTERISTIC_UUID
import io.github.legion2.badge_dashboard.data.DashboardManager
import io.github.legion2.badge_dashboard.data.FakeBlueFalconEngine
import io.github.legion2.badge_dashboard.data.FakeBluetoothCharacteristic
import io.github.legion2.badge_dashboard.data.FakeBluetoothPeripheral
import io.github.legion2.badge_dashboard.data.FakeBluetoothService
import io.github.legion2.badge_dashboard.data.InMemoryPersistentConfig
import io.github.legion2.badge_dashboard.data.PersistentConfig
import io.github.legion2.badge_dashboard.data.SERVICE_UUID
import io.github.legion2.badge_dashboard.ai.ProgramAssistant
import io.github.legion2.badge_dashboard.data.MemorySecretStore
import io.github.legion2.badge_dashboard.data.ProgramLibrary
import io.github.legion2.badge_dashboard.data.RunStore
import io.github.legion2.badge_dashboard.data.SecretStore
import io.github.legion2.badge_dashboard.data.StreamManager
import io.github.legion2.badge_dashboard.sensors.OrientationSensor
import io.github.legion2.badge_dashboard.sensors.StepCountSensor
import io.github.legion2.badge_dashboard.service.Service
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

internal class FakeService : Service {
    var startCount = 0

    override fun startService() {
        startCount++
    }
}

internal class FakeAudioInput : AudioInput {
    override fun getAudioFlow(): Flow<ShortArray> = emptyFlow()

    override fun checkPermission(): Boolean = false

    override fun getAudioStatus(): String = "Test audio stub"

    override fun requestPermission() = Unit
}

internal class FakeOrientationSensor : OrientationSensor {
    override val orientationFlow: Flow<Triple<Float, Float, Float>> = flowOf(Triple(0f, 0f, 0f))
}

internal class FakeStepCountSensor : StepCountSensor {
    override fun getStepCount(): Flow<Int> = flowOf(0)
}

@OptIn(ExperimentalTestApi::class)
class AppUiIntegrationTest {
    private var appScope: CoroutineScope? = null

    @AfterTest
    fun tearDown() {
        appScope?.cancel()
        appScope = null
        stopKoin()
    }

    @Test
    fun appRendersWithGlobalKoinStartsScanAndOpensSettingsModalBottomSheet() =
        runComposeUiTest {
            stopKoin()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            appScope = scope

            val engine = FakeBlueFalconEngine(scope)
            val service = FakeService()
            val config = InMemoryPersistentConfig()

            val characteristic = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val bleService = FakeBluetoothService(uuid = SERVICE_UUID, characteristics = listOf(characteristic))
            val rawPeripheral =
                FakeBluetoothPeripheral(
                    name = "Test Badge",
                    uuid = "badge-ui-1",
                    services = listOf(bleService),
                    characteristics = listOf(characteristic),
                )
            engine.peripheralsFlow.value = setOf(rawPeripheral)
            engine.onConnect = { peripheral ->
                engine.connectionStateUpdatesFlow.emit(
                    ConnectionStateUpdate(peripheral, BluetoothPeripheralState.Connected),
                )
                engine.serviceDiscoveryUpdatesFlow.emit(
                    ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.ServicesDiscovered),
                )
                engine.serviceDiscoveryUpdatesFlow.emit(
                    ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, bleService),
                )
            }

            // Mirrors MainActivity / MainViewController: global startKoin without KoinContext wrapper.
            val koinApp =
                startKoin {
                    modules(
                        module {
                            single<CoroutineScope> { scope }
                            single<OrientationSensor> { FakeOrientationSensor() }
                            single<StepCountSensor> { FakeStepCountSensor() }
                            single<PersistentConfig> { config }
                            single<BlueFalconEngine> { engine }
                            single<Service> { service }
                            single<AudioInput> { FakeAudioInput() }
                            singleOf(::BLE)
                            singleOf(::ProgramLibrary)
                            singleOf(::DashboardManager)
                            singleOf(::StreamManager)
                            singleOf(::RunStore)
                            single<SecretStore> { MemorySecretStore() }
                            single { ProgramAssistant() }
                        },
                    )
                }

            // Pin to the static Clock dashboard during UI assertions so high-FPS animations do not starve waitForIdle() on CI.
            val dashboardManager = koinApp.koin.get<DashboardManager>()
            dashboardManager.setDashboardSelectionOverride("dashboardTime")

            setContent {
                App()
            }

            waitUntil(timeoutMillis = 5_000) {
                engine.isScanning && service.startCount == 1
            }

            assertTrue(engine.isScanning, "App LaunchedEffect should start BLE scanning")
            assertTrue(service.startCount == 1, "App LaunchedEffect should start background service")

            onNodeWithText("Select Dashboard").assertIsDisplayed()

            // Exercise the migrated Material 3 rememberBottomSheetState(initialValue = SheetValue.Hidden)
            onNodeWithContentDescription("Settings").performClick()
            waitForIdle()

            onNodeWithText("Text Configuration").assertIsDisplayed()
        }

    @Test
    fun streamManagerConnectsAndStreamsFramesToTargetedPeripheral() =
        runBlocking {
            stopKoin()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            appScope = scope

            val engine = FakeBlueFalconEngine(scope)
            val service = FakeService()
            val config = InMemoryPersistentConfig()

            val characteristic = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val bleService = FakeBluetoothService(uuid = SERVICE_UUID, characteristics = listOf(characteristic))
            val rawPeripheral =
                FakeBluetoothPeripheral(
                    name = "Test Badge",
                    uuid = "badge-stream-1",
                    services = listOf(bleService),
                    characteristics = listOf(characteristic),
                )
            engine.peripheralsFlow.value = setOf(rawPeripheral)
            engine.onConnect = { peripheral ->
                engine.connectionStateUpdatesFlow.emit(
                    ConnectionStateUpdate(peripheral, BluetoothPeripheralState.Connected),
                )
                engine.serviceDiscoveryUpdatesFlow.emit(
                    ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.ServicesDiscovered),
                )
                engine.serviceDiscoveryUpdatesFlow.emit(
                    ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, bleService),
                )
            }

            val koinApp =
                startKoin {
                    modules(
                        module {
                            single<CoroutineScope> { scope }
                            single<OrientationSensor> { FakeOrientationSensor() }
                            single<StepCountSensor> { FakeStepCountSensor() }
                            single<PersistentConfig> { config }
                            single<BlueFalconEngine> { engine }
                            single<Service> { service }
                            single<AudioInput> { FakeAudioInput() }
                            singleOf(::BLE)
                            singleOf(::ProgramLibrary)
                            singleOf(::DashboardManager)
                            singleOf(::StreamManager)
                            singleOf(::RunStore)
                            single<SecretStore> { MemorySecretStore() }
                            single { ProgramAssistant() }
                        },
                    )
                }

            val dashboardManager = koinApp.koin.get<DashboardManager>()
            dashboardManager.setDashboardSelectionOverride("dashboardSineWave")

            val streamManager = koinApp.koin.get<StreamManager>()
            streamManager.setTargets(setOf(rawPeripheral.uuid))

            val writes =
                withTimeout(5.seconds) {
                    engine.recordedWritesFlow.first { recorded ->
                        recorded.any {
                            it.peripheralUuid == rawPeripheral.uuid &&
                                it.characteristicUuid == CHARACTERISTIC_UUID &&
                                it.writeType == CharacteristicWriteType.WithoutResponse &&
                                it.payload.size == 17
                        }
                    }
                }

            assertTrue(
                engine.connectedUuids.contains(rawPeripheral.uuid),
                "StreamManager should connect to targeted peripheral",
            )
            assertTrue(
                writes.isNotEmpty(),
                "StreamManager should stream rendered frames over BLE",
            )
        }
}
