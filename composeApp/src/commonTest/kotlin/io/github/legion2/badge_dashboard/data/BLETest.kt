package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.core.BlueFalconEngine
import dev.bluefalcon.core.BluetoothCharacteristic
import dev.bluefalcon.core.BluetoothPeripheralState
import dev.bluefalcon.core.CharacteristicWriteResult
import dev.bluefalcon.core.CharacteristicWriteType
import dev.bluefalcon.core.ConnectionStateUpdate
import dev.bluefalcon.core.ServiceDiscoveryPhase
import dev.bluefalcon.core.ServiceDiscoveryUpdate
import dev.bluefalcon.core.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class BLETest {
    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    private fun startBleWithFakeEngine(scope: CoroutineScope): Pair<BLE, FakeBlueFalconEngine> {
        stopKoin()
        val engine = FakeBlueFalconEngine(scope)
        startKoin {
            modules(
                module {
                    single<BlueFalconEngine> { engine }
                    single<CoroutineScope> { scope }
                },
            )
        }
        return BLE() to engine
    }

    @Test
    fun startAndStopScanUsesServiceFilterAndClearsState() =
        runTest(UnconfinedTestDispatcher()) {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)

            ble.startScan()
            advanceUntilIdle()

            assertTrue(ble.isScanning.value)
            assertTrue(engine.isScanning)
            assertEquals(1, engine.scanFiltersHistory.size)
            assertEquals(listOf(SERVICE_UUID), engine.scanFiltersHistory.single().map { it.uuid })

            val rawPeripheral = FakeBluetoothPeripheral(name = "LED Badge", uuid = "badge-1")
            engine.peripheralsFlow.value = setOf(rawPeripheral)
            engine.connectionStateUpdatesFlow.emit(
                ConnectionStateUpdate(rawPeripheral, BluetoothPeripheralState.Connected),
            )
            advanceUntilIdle()

            assertTrue(ble.peripherals.first().single().isConnected)

            ble.stopScan()
            advanceUntilIdle()

            assertFalse(ble.isScanning.value)
            assertFalse(engine.isScanning)
            assertEquals(1, engine.stopScanningCalls)
            val afterStop = ble.peripherals.first().single()
            assertFalse(afterStop.isConnected)
            assertTrue(afterStop.services.isEmpty())
            assertTrue(afterStop.characteristics.isEmpty())
        }

    @Test
    fun connectionAndServiceDiscoveryFlowPopulatesServicesAndCharacteristics() =
        runTest(UnconfinedTestDispatcher()) {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)
            advanceUntilIdle()

            val characteristic = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val service = FakeBluetoothService(uuid = SERVICE_UUID, characteristics = listOf(characteristic))
            val rawPeripheral =
                FakeBluetoothPeripheral(
                    name = "LED Badge",
                    uuid = "badge-2",
                    services = listOf(service),
                    characteristics = listOf(characteristic),
                )
            engine.peripheralsFlow.value = setOf(rawPeripheral)

            engine.connectionStateUpdatesFlow.emit(
                ConnectionStateUpdate(rawPeripheral, BluetoothPeripheralState.Connected),
            )
            advanceUntilIdle()

            assertEquals(
                listOf("badge-2" to listOf(SERVICE_UUID, DEVICE_INFORMATION_UUID)),
                engine.discoveredServiceRequests,
            )

            engine.serviceDiscoveryUpdatesFlow.emit(
                ServiceDiscoveryUpdate(rawPeripheral, ServiceDiscoveryPhase.ServicesDiscovered),
            )
            advanceUntilIdle()

            assertEquals(
                listOf("badge-2" to SERVICE_UUID),
                engine.discoveredCharacteristicRequests,
            )

            engine.serviceDiscoveryUpdatesFlow.emit(
                ServiceDiscoveryUpdate(rawPeripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, service),
            )
            advanceUntilIdle()

            val discovered = ble.peripherals.first().single()
            assertTrue(discovered.isConnected)
            assertTrue(SERVICE_UUID in discovered.services)
            assertTrue(CHARACTERISTIC_UUID in discovered.characteristics)
        }

    @Test
    fun sendDataStreamWritesPaddedChunksWithoutResponseAndRetriesTransientFailure() =
        runTest {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)

            val characteristic = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val service = FakeBluetoothService(uuid = SERVICE_UUID, characteristics = listOf(characteristic))
            val rawPeripheral =
                FakeBluetoothPeripheral(
                    name = "LED Badge",
                    uuid = "badge-3",
                    services = listOf(service),
                    characteristics = listOf(characteristic),
                )
            val peripheral =
                Peripheral(
                    name = rawPeripheral.name,
                    uuid = rawPeripheral.uuid,
                    isConnected = true,
                    services = mapOf(SERVICE_UUID to service),
                    characteristics = mapOf(CHARACTERISTIC_UUID to characteristic),
                    peripheral = rawPeripheral,
                )

            var attempt = 0
            engine.writeHandler = { _, _, _, _ ->
                attempt++
                if (attempt == 1) {
                    CharacteristicWriteResult.Backpressured
                } else {
                    CharacteristicWriteResult.Sent
                }
            }

            // 20 bytes -> 2 chunks: [0, b0..b15] (17 bytes) and [1, b16..b19, 0..0] (17 bytes)
            val frame = UByteArray(20) { (it + 1).toUByte() }
            ble.sendDataStream(frame, peripheral)

            // 1 failed attempt + 1 retry for chunk 0, plus 1 attempt for chunk 1 = 3 writes total
            assertEquals(3, engine.recordedWrites.size)
            assertTrue(engine.recordedWrites.all { it.writeType == CharacteristicWriteType.WithoutResponse })

            val chunk0 = engine.recordedWrites[1].payload
            assertEquals(17, chunk0.size)
            assertEquals(0.toByte(), chunk0[0])
            assertEquals(1.toByte(), chunk0[1])
            assertEquals(16.toByte(), chunk0[16])

            val chunk1 = engine.recordedWrites[2].payload
            assertEquals(17, chunk1.size)
            assertEquals(1.toByte(), chunk1[0])
            assertContentEquals(byteArrayOf(17, 18, 19, 20), chunk1.sliceArray(1..4))
            assertTrue(chunk1.sliceArray(5..16).all { it == 0.toByte() })
        }

    @Test
    fun sendDataStreamUsesTheCharacteristicOfTheLastDiscovery() =
        runTest {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)

            val outdated = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val current = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val rawPeripheral = FakeBluetoothPeripheral(name = "LED Badge", uuid = "badge-6", characteristics = listOf(current))
            val peripheral =
                Peripheral(
                    name = rawPeripheral.name,
                    uuid = rawPeripheral.uuid,
                    isConnected = true,
                    services = emptyMap(),
                    characteristics = mapOf(CHARACTERISTIC_UUID to outdated),
                    peripheral = rawPeripheral,
                )
            // Like Android, which refuses objects from before the last service discovery
            engine.writeHandler = { _, characteristic, _, _ ->
                if (characteristic === current) {
                    CharacteristicWriteResult.Sent
                } else {
                    CharacteristicWriteResult.Failed(IllegalArgumentException("not part of the active GATT"))
                }
            }

            ble.sendDataStream(UByteArray(16) { 0xFFu }, peripheral)

            assertEquals(1, engine.recordedWrites.size)
        }

    @Test
    fun sendDataStreamThrowsAfterRetriesExhaustedOnFailure() =
        runTest {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)

            val characteristic = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val rawPeripheral = FakeBluetoothPeripheral(name = "LED Badge", uuid = "badge-4")
            val peripheral =
                Peripheral(
                    name = rawPeripheral.name,
                    uuid = rawPeripheral.uuid,
                    isConnected = true,
                    services = emptyMap(),
                    characteristics = mapOf(CHARACTERISTIC_UUID to characteristic),
                    peripheral = rawPeripheral,
                )

            engine.writeHandler = { _, _, _, _ ->
                CharacteristicWriteResult.Failed(IllegalStateException("GATT error 133"))
            }

            assertFailsWith<RuntimeException> {
                ble.sendDataStream(UByteArray(16) { 0xFFu }, peripheral)
            }
            // Initial attempt + 3 retries (attempt < 3) = 4 total attempts
            assertEquals(4, engine.recordedWrites.size)
        }

    @Test
    fun sendDataStreamFallsBackToLegacyWriteWhenEngineReturnsUnsupported() =
        runTest {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)

            val characteristic = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val rawPeripheral = FakeBluetoothPeripheral(name = "LED Badge", uuid = "badge-5")
            val peripheral =
                Peripheral(
                    name = rawPeripheral.name,
                    uuid = rawPeripheral.uuid,
                    isConnected = true,
                    services = emptyMap(),
                    characteristics = mapOf(CHARACTERISTIC_UUID to characteristic),
                    peripheral = rawPeripheral,
                )

            engine.writeHandler = { _, _, _, _ -> CharacteristicWriteResult.Unsupported }

            ble.sendDataStream(UByteArray(4) { 0xAAu }, peripheral)

            assertEquals(2, engine.recordedWrites.size)
            assertEquals(CharacteristicWriteType.WithoutResponse, engine.recordedWrites[0].writeType)
            assertEquals(1, engine.recordedWrites[1].legacyWriteType)
        }

    private fun reportText(
        stage: Int,
        wasm: ByteArray,
    ) = "P1$stage" + "0000" + crc32(wasm).toString(16).padStart(8, '0')

    @Test
    fun sendProgramReadsTheReportThroughTheCharacteristicOfTheLastDiscovery() =
        runTest(UnconfinedTestDispatcher()) {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)

            val outdatedWrite = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val outdatedReport = FakeBluetoothCharacteristic(uuid = SOFTWARE_REVISION_UUID)
            val currentWrite = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val currentReport = FakeBluetoothCharacteristic(uuid = SOFTWARE_REVISION_UUID)
            val rawPeripheral =
                FakeBluetoothPeripheral(
                    name = "LED Badge",
                    uuid = "badge-7",
                    characteristics = listOf(currentWrite, currentReport),
                )
            val peripheral =
                Peripheral(
                    name = rawPeripheral.name,
                    uuid = rawPeripheral.uuid,
                    isConnected = true,
                    services = emptyMap(),
                    characteristics = mapOf(CHARACTERISTIC_UUID to outdatedWrite, SOFTWARE_REVISION_UUID to outdatedReport),
                    peripheral = rawPeripheral,
                )
            val wasm = ByteArray(20) { it.toByte() }
            var reads = 0
            // Like Android, which refuses objects from before the last service discovery
            engine.writeHandler = { _, characteristic, _, _ ->
                if (characteristic === currentWrite) {
                    CharacteristicWriteResult.Sent
                } else {
                    CharacteristicWriteResult.Failed(IllegalArgumentException("not part of the active GATT"))
                }
            }
            engine.readHandler = { _, characteristic ->
                check(characteristic === currentReport) { "the report was read from an outdated characteristic" }
                reads++
                // At first the badge still waits for the program, then it runs it
                (if (reads == 1) reportText(2, wasm) else reportText(3, wasm)).encodeToByteArray()
            }

            val result = ble.sendProgram(wasm, peripheral)

            assertEquals(UploadResult.Running, result)
            assertTrue(engine.recordedWrites.isNotEmpty())
        }

    @Test
    fun readProgramReportSaysWhatStageTheProgramIsIn() =
        runTest(UnconfinedTestDispatcher()) {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)

            val outdatedReport = FakeBluetoothCharacteristic(uuid = SOFTWARE_REVISION_UUID)
            val currentReport = FakeBluetoothCharacteristic(uuid = SOFTWARE_REVISION_UUID)
            val rawPeripheral =
                FakeBluetoothPeripheral(name = "LED Badge", uuid = "badge-8", characteristics = listOf(currentReport))
            val peripheral =
                Peripheral(
                    name = rawPeripheral.name,
                    uuid = rawPeripheral.uuid,
                    isConnected = true,
                    services = emptyMap(),
                    characteristics = mapOf(SOFTWARE_REVISION_UUID to outdatedReport),
                    peripheral = rawPeripheral,
                )
            val wasm = ByteArray(12) { it.toByte() }
            engine.readHandler = { _, characteristic ->
                check(characteristic === currentReport) { "the report was read from an outdated characteristic" }
                reportText(3, wasm).encodeToByteArray()
            }

            assertEquals(BadgeReport.Line(3, crc32(wasm)), ble.readProgramReport(peripheral))
        }

    @Test
    fun readProgramReportTellsAnOldFirmwareFromOneThatDidNotAnswer() =
        runTest(UnconfinedTestDispatcher()) {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)

            val report = FakeBluetoothCharacteristic(uuid = SOFTWARE_REVISION_UUID)
            val rawPeripheral = FakeBluetoothPeripheral(name = "LED Badge", uuid = "badge-9", characteristics = listOf(report))
            fun peripheral(characteristics: Map<Uuid, BluetoothCharacteristic>) =
                Peripheral(
                    name = rawPeripheral.name,
                    uuid = rawPeripheral.uuid,
                    isConnected = true,
                    services = emptyMap(),
                    characteristics = characteristics,
                    peripheral = rawPeripheral,
                )

            // A firmware without the Device Information report does not even get asked
            assertEquals(BadgeReport.Unsupported, ble.readProgramReport(peripheral(emptyMap<Uuid, BluetoothCharacteristic>())))

            engine.readHandler = { _, _ -> null }
            assertEquals(BadgeReport.Unanswered, ble.readProgramReport(peripheral(mapOf(SOFTWARE_REVISION_UUID to report))))
            engine.readHandler = { _, _ -> "N/A".encodeToByteArray() }
            assertEquals(BadgeReport.Unsupported, ble.readProgramReport(peripheral(mapOf(SOFTWARE_REVISION_UUID to report))))
        }

    @Test
    fun aReportCharacteristicThatHasNotArrivedYetIsNotOldFirmware() =
        runTest(UnconfinedTestDispatcher()) {
            val (ble, engine) = startBleWithFakeEngine(backgroundScope)
            val characteristic = FakeBluetoothCharacteristic(uuid = CHARACTERISTIC_UUID)
            val report = FakeBluetoothCharacteristic(uuid = SOFTWARE_REVISION_UUID)
            val programService = FakeBluetoothService(uuid = SERVICE_UUID, characteristics = listOf(characteristic))
            val informationService = FakeBluetoothService(uuid = DEVICE_INFORMATION_UUID, characteristics = listOf(report))
            val rawPeripheral =
                FakeBluetoothPeripheral(
                    name = "LED Badge",
                    uuid = "badge-10",
                    services = listOf(programService, informationService),
                    characteristics = listOf(characteristic),
                )
            engine.peripheralsFlow.value = setOf(rawPeripheral)
            engine.connectionStateUpdatesFlow.emit(ConnectionStateUpdate(rawPeripheral, BluetoothPeripheralState.Connected))
            advanceUntilIdle()
            engine.serviceDiscoveryUpdatesFlow.emit(ServiceDiscoveryUpdate(rawPeripheral, ServiceDiscoveryPhase.ServicesDiscovered))
            advanceUntilIdle()
            // Android reports the characteristics of one service, and the other only later
            engine.serviceDiscoveryUpdatesFlow.emit(
                ServiceDiscoveryUpdate(rawPeripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, programService),
            )
            advanceUntilIdle()

            val partial = ble.peripherals.first().single()
            assertTrue(CHARACTERISTIC_UUID in partial.characteristics)
            assertFalse(partial.characteristicsDiscovered)
            assertEquals(BadgeReport.NotRead, ble.readProgramReport(partial))

            rawPeripheral.characteristics = listOf(characteristic, report)
            engine.serviceDiscoveryUpdatesFlow.emit(
                ServiceDiscoveryUpdate(rawPeripheral, ServiceDiscoveryPhase.CharacteristicsDiscovered, informationService),
            )
            advanceUntilIdle()

            val discovered = ble.peripherals.first().single()
            assertTrue(discovered.characteristicsDiscovered)
            val wasm = ByteArray(12) { it.toByte() }
            engine.readHandler = { _, _ -> reportText(3, wasm).encodeToByteArray() }
            assertEquals(BadgeReport.Line(3, crc32(wasm)), ble.readProgramReport(discovered))
            // The characteristic is there and still gives no report: that is an old firmware
            engine.readHandler = { _, _ -> "N/A".encodeToByteArray() }
            assertEquals(BadgeReport.Unsupported, ble.readProgramReport(discovered))
        }

    @Test
    fun getTimeEncodesYearMonthDayAndTimeCorrectly() {
        // 2026-12-28T13:04:05Z -> year=2026 (0xEA), month=12 (0x0C), day=28 (0x1C), 13 (0x0D), 04 (0x04), 05 (0x05)
        val clock = FixedClock(Instant.parse("2026-12-28T13:04:05Z"))
        val hex = getTime(clock, TimeZone.UTC)
        assertEquals("ea0c1c0d0405", hex)
    }
}
