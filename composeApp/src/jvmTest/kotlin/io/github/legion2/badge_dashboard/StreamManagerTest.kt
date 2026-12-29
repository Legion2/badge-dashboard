package io.github.legion2.badge_dashboard

import dev.bluefalcon.core.BlueFalconEngine
import dev.bluefalcon.core.BluetoothPeripheralState
import dev.bluefalcon.core.CharacteristicWriteType
import dev.bluefalcon.core.ConnectionStateUpdate
import dev.bluefalcon.core.ServiceDiscoveryPhase
import dev.bluefalcon.core.ServiceDiscoveryUpdate
import io.github.legion2.badge_dashboard.data.AudioInput
import io.github.legion2.badge_dashboard.data.BLE
import io.github.legion2.badge_dashboard.data.BadgeShows
import io.github.legion2.badge_dashboard.data.CHARACTERISTIC_UUID
import io.github.legion2.badge_dashboard.data.DEVICE_INFORMATION_UUID
import io.github.legion2.badge_dashboard.data.DashboardManager
import io.github.legion2.badge_dashboard.data.FakeBlueFalconEngine
import io.github.legion2.badge_dashboard.data.FakeBluetoothCharacteristic
import io.github.legion2.badge_dashboard.data.FakeBluetoothPeripheral
import io.github.legion2.badge_dashboard.data.FakeBluetoothService
import io.github.legion2.badge_dashboard.data.InMemoryPersistentConfig
import io.github.legion2.badge_dashboard.data.MemorySecretStore
import io.github.legion2.badge_dashboard.data.PersistentConfig
import io.github.legion2.badge_dashboard.data.ProgramLibrary
import io.github.legion2.badge_dashboard.data.SERVICE_UUID
import io.github.legion2.badge_dashboard.data.SOFTWARE_REVISION_UUID
import io.github.legion2.badge_dashboard.data.SecretStore
import io.github.legion2.badge_dashboard.data.StreamManager
import io.github.legion2.badge_dashboard.data.UploadResult
import io.github.legion2.badge_dashboard.data.crc32
import io.github.legion2.badge_dashboard.sensors.OrientationSensor
import io.github.legion2.badge_dashboard.sensors.StepCountSensor
import io.github.legion2.badge_dashboard.service.Service
import io.github.legion2.badge_dashboard.wasm.NEW_PROGRAM_SOURCE
import io.github.legion2.badge_dashboard.wasm.compileWat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * What StreamManager really sends to a badge, and what it says the badge shows, against a fake Bluetooth engine.
 * The engine is the fake of the other tests: no badge is involved.
 */
class StreamManagerTest {
    private lateinit var scope: CoroutineScope
    private lateinit var engine: FakeBlueFalconEngine
    private val config = InMemoryPersistentConfig()
    private val badgeUuid = "badge-stream"

    @BeforeTest
    fun setUp() {
        stopKoin()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        engine = FakeBlueFalconEngine(scope)
        startKoin {
            modules(
                module {
                    single<CoroutineScope> { scope }
                    single<OrientationSensor> { FakeOrientationSensor() }
                    single<StepCountSensor> { FakeStepCountSensor() }
                    single<PersistentConfig> { config }
                    single<BlueFalconEngine> { engine }
                    single<Service> { FakeService() }
                    single<AudioInput> { FakeAudioInput() }
                    single<SecretStore> { MemorySecretStore() }
                    singleOf(::BLE)
                    singleOf(::ProgramLibrary)
                    singleOf(::DashboardManager)
                    singleOf(::StreamManager)
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        stopKoin()
    }

    private inline fun <reified T : Any> get(): T = GlobalContext.get().get()

    private fun report(stage: Int, wasm: ByteArray): ByteArray =
        ("P1$stage" + "0000" + crc32(wasm).toString(16).padStart(8, '0')).encodeToByteArray()

    /**
     * A connected badge whose Software Revision String answers with [answer]. Like Android, the two services
     * report their characteristics one after the other, never together: [informationFirst] picks whether
     * the Device Information service with the report comes first or the program service with the write.
     */
    private fun connectedBadge(
        informationFirst: Boolean = false,
        answer: () -> ByteArray?,
    ) {
        val write = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
        val revision = FakeBluetoothCharacteristic(uuid = SOFTWARE_REVISION_UUID)
        val programService = FakeBluetoothService(uuid = SERVICE_UUID, characteristics = listOf(write))
        val informationService = FakeBluetoothService(uuid = DEVICE_INFORMATION_UUID, characteristics = listOf(revision))
        val rawPeripheral =
            FakeBluetoothPeripheral(
                name = "Test Badge",
                uuid = badgeUuid,
                services = listOf(programService, informationService),
                characteristics = listOf(write),
            )
        engine.peripheralsFlow.value = setOf(rawPeripheral)
        engine.onConnect = { peripheral ->
            engine.connectionStateUpdatesFlow.emit(ConnectionStateUpdate(peripheral, BluetoothPeripheralState.Connected))
            engine.serviceDiscoveryUpdatesFlow.emit(ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.ServicesDiscovered))
            if (informationFirst) {
                rawPeripheral.characteristics = listOf(revision)
                engine.serviceDiscoveryUpdatesFlow.emit(
                    ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, informationService),
                )
                rawPeripheral.characteristics = listOf(write, revision)
                engine.serviceDiscoveryUpdatesFlow.emit(
                    ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, programService),
                )
            } else {
                engine.serviceDiscoveryUpdatesFlow.emit(
                    ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, programService),
                )
                rawPeripheral.characteristics = listOf(write, revision)
                engine.serviceDiscoveryUpdatesFlow.emit(
                    ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, informationService),
                )
            }
        }
        engine.readHandler = { _, characteristic -> if (characteristic.uuid == SOFTWARE_REVISION_UUID) answer() else null }
    }

    @Test
    fun whatTheBadgeShowsIsTakenFromItsOwnReport() = runBlocking<Unit> {
            val wasm = compileWat(NEW_PROGRAM_SOURCE).wasm
            var stage = 0
            connectedBadge { report(stage, wasm) }
            val streamManager = get<StreamManager>()
            val library = get<ProgramLibrary>()
            val program = library.create()
            // No frames go out, so only the badge's report says what it does
            streamManager.paused.value = true
            streamManager.setTargets(setOf(badgeUuid))

            withTimeout(15.seconds) { streamManager.shows.first { it == BadgeShows.NoProgram } }

            stage = 3
            val running = withTimeout(15.seconds) { streamManager.shows.first { it is BadgeShows.Running } }
            assertIs<BadgeShows.Running>(running)
            assertEquals(program.id, running.program.id)
            assertEquals(program.name, running.program.name)
        }

    @Test
    fun aBadgeThatTellsItsReportOnlyInTheSecondServiceIsStillRead() = runBlocking<Unit> {
            val wasm = compileWat(NEW_PROGRAM_SOURCE).wasm
            val write = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val revision = FakeBluetoothCharacteristic(uuid = SOFTWARE_REVISION_UUID)
            // Like Android, the two services report their characteristics one after the other
            val programService = FakeBluetoothService(uuid = SERVICE_UUID, characteristics = listOf(write))
            val informationService = FakeBluetoothService(uuid = DEVICE_INFORMATION_UUID, characteristics = listOf(revision))
            val rawPeripheral =
                FakeBluetoothPeripheral(
                    name = "Test Badge",
                    uuid = badgeUuid,
                    services = listOf(programService, informationService),
                    characteristics = listOf(write),
                )
            engine.peripheralsFlow.value = setOf(rawPeripheral)
            engine.onConnect = { peripheral ->
                engine.connectionStateUpdatesFlow.emit(ConnectionStateUpdate(peripheral, BluetoothPeripheralState.Connected))
                engine.serviceDiscoveryUpdatesFlow.emit(ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.ServicesDiscovered))
                engine.serviceDiscoveryUpdatesFlow.emit(ServiceDiscoveryUpdate(peripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, programService))
            }
            engine.readHandler = { _, characteristic -> if (characteristic.uuid == SOFTWARE_REVISION_UUID) report(3, wasm) else null }
            val streamManager = get<StreamManager>()
            val library = get<ProgramLibrary>()
            val program = library.create()
            streamManager.paused.value = true
            streamManager.setTargets(setOf(badgeUuid))

            // The write service is there, so the badge is asked, but its report characteristic has not arrived yet
            val unknown = withTimeout(15.seconds) { streamManager.shows.first { it is BadgeShows.CannotTell } }
            assertIs<BadgeShows.CannotTell>(unknown)
            assertTrue("does not report on programs" !in unknown.why, unknown.why)

            // The report characteristic arrives in a second CharacteristicsDiscovered
            rawPeripheral.characteristics = listOf(write, revision)
            engine.serviceDiscoveryUpdatesFlow.emit(
                ServiceDiscoveryUpdate(rawPeripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, informationService),
            )

            val running = withTimeout(15.seconds) { streamManager.shows.first { it is BadgeShows.Running } }
            assertIs<BadgeShows.Running>(running)
            assertEquals(program.id, running.program.id)
            assertEquals(program.name, running.program.name)
        }

    @Test
    fun aBadgeWhoseReportServiceArrivesFirstIsReadAllTheSame() = runBlocking<Unit> {
            val wasm = compileWat(NEW_PROGRAM_SOURCE).wasm
            connectedBadge(informationFirst = true) { report(3, wasm) }
            val streamManager = get<StreamManager>()
            val library = get<ProgramLibrary>()
            val program = library.create()
            streamManager.paused.value = true
            streamManager.setTargets(setOf(badgeUuid))

            val running = withTimeout(15.seconds) { streamManager.shows.first { it is BadgeShows.Running } }
            assertIs<BadgeShows.Running>(running)
            assertEquals(program.id, running.program.id)
            assertEquals(program.name, running.program.name)
        }

    @Test
    fun streamFromAppSendsFramesOfTheProgramAndSaysSo() = runBlocking<Unit> {
            val wasm = compileWat(NEW_PROGRAM_SOURCE).wasm
            connectedBadge { report(3, wasm) }
            val streamManager = get<StreamManager>()
            val library = get<ProgramLibrary>()
            val program = library.create()
            streamManager.paused.value = true
            streamManager.setTargets(setOf(badgeUuid))
            withTimeout(15.seconds) { streamManager.shows.first { it is BadgeShows.Running } }
            val writesWhilePaused = engine.recordedWrites.size

            streamManager.streamProgram(program.id, NEW_PROGRAM_SOURCE)

            val streaming = withTimeout(15.seconds) { streamManager.shows.first { it is BadgeShows.Streaming } }
            assertIs<BadgeShows.Streaming>(streaming)
            assertEquals("Badge Program", streaming.dashboard)
            assertEquals(program.name, streaming.program)
            assertEquals(program.id, streaming.kept?.id)
            assertTrue(!streamManager.paused.value)
            // Frames go out as 17-byte packets written without response
            withTimeout(5.seconds) {
                engine.recordedWritesFlow.first { writes ->
                    writes.drop(writesWhilePaused).any { it.writeType == CharacteristicWriteType.WithoutResponse && it.payload.size == 17 }
                }
            }
        }

    @Test
    fun sendingAProgramHoldsTheFramesBackAndRemembersWhatWasSent() = runBlocking<Unit> {
            val wasm = compileWat(NEW_PROGRAM_SOURCE).wasm
            var reads = 0
            connectedBadge {
                reads++
                // First the report the upload asks before it starts, then the badge playing the program
                report(if (reads <= 1) 2 else 3, wasm)
            }
            val streamManager = get<StreamManager>()
            val library = get<ProgramLibrary>()
            val program = library.create()
            streamManager.setTargets(setOf(badgeUuid))
            streamManager.paused.value = false
            withTimeout(5.seconds) { streamManager.connectedTargets.first { it.isNotEmpty() } }

            val result = streamManager.sendProgram(wasm, program)

            assertEquals(UploadResult.Running, result)
            assertTrue(streamManager.paused.value, "frames have to be held back after a program was sent")
            val sent = streamManager.sent.first()
            assertEquals(program.id, sent[badgeUuid]?.programId)
            assertEquals(crc32(wasm).toString(16).padStart(8, '0'), sent[badgeUuid]?.crc)
            val running = withTimeout(15.seconds) { streamManager.shows.first { it is BadgeShows.Running } }
            assertIs<BadgeShows.Running>(running)
            assertEquals(program.id, running.program.id)
        }
}
