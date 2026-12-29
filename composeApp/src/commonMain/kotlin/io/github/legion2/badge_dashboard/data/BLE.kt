package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.core.BlueFalcon
import dev.bluefalcon.core.BlueFalconEngine
import dev.bluefalcon.core.BluetoothCharacteristic
import dev.bluefalcon.core.BluetoothPeripheral
import dev.bluefalcon.core.BluetoothPeripheralState
import dev.bluefalcon.core.BluetoothService
import dev.bluefalcon.core.CharacteristicReadResult
import dev.bluefalcon.core.CharacteristicWriteResult
import dev.bluefalcon.core.CharacteristicWriteType
import dev.bluefalcon.core.ServiceDiscoveryPhase
import dev.bluefalcon.core.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Duration.Companion.seconds

internal val SERVICE_UUID = uuidFromString("0000FEE0-0000-1000-8000-00805F9B34FB")
internal val CHARACTERISTIC_UUID = uuidFromString("0000FEE1-0000-1000-8000-00805F9B34FB")

/** Device Information, whose Software Revision String reports on the program a badge was sent. */
internal val DEVICE_INFORMATION_UUID = uuidFromString("0000180A-0000-1000-8000-00805F9B34FB")
internal val SOFTWARE_REVISION_UUID = uuidFromString("00002A28-0000-1000-8000-00805F9B34FB")

data class Peripheral(
    val name: String?,
    val uuid: String,
    val isConnected: Boolean,
    val services: Map<Uuid, BluetoothService>,
    val characteristics: Map<Uuid, BluetoothCharacteristic>,
    val peripheral: BluetoothPeripheral,
    /** The services whose characteristics have arrived, see [characteristicsDiscovered]. */
    val servicesWithCharacteristics: Set<Uuid> = emptySet(),
)

/**
 * True once every discovered service the app asked for has reported its characteristics. Android
 * answers the two services one after the other, so in between a connected badge has only part of its
 * characteristics and has not said yet whether its firmware reports on programs at all.
 */
val Peripheral.characteristicsDiscovered: Boolean
    get() {
        val asked = services.keys.filter { it == SERVICE_UUID || it == DEVICE_INFORMATION_UUID }
        return asked.all { it in servicesWithCharacteristics }
    }

class BLE : KoinComponent {
    private val blueFalconEngine: BlueFalconEngine by inject()
    private val coroutineScope: CoroutineScope by inject()

    val isScanning = MutableStateFlow(false)
    private val sendMutex = Mutex()

    private val peripheralIsConnected = MutableStateFlow(emptyMap<String, Boolean>())
    private val servicesOfPeripheral =
        MutableStateFlow(emptyMap<String, Map<Uuid, BluetoothService>>())
    private val characteristicsOfServicePerPeripheral =
        MutableStateFlow(emptyMap<String, Map<Uuid, BluetoothCharacteristic>>())
    private val servicesWithCharacteristics = MutableStateFlow(emptyMap<String, Set<Uuid>>())

    val blueFalcon = BlueFalcon(blueFalconEngine)

    init {
        blueFalcon.connectionStateUpdates
            .onEach { update ->
                when (update.state) {
                    BluetoothPeripheralState.Connected -> {
                        peripheralIsConnected.update {
                            it + (update.peripheral.uuid to true)
                        }
                        blueFalcon.discoverServices(
                            update.peripheral,
                            serviceUUIDs = listOf(SERVICE_UUID, DEVICE_INFORMATION_UUID),
                        )
                    }

                    BluetoothPeripheralState.Disconnected -> {
                        peripheralIsConnected.update {
                            it + (update.peripheral.uuid to false)
                        }
                    }

                    else -> Unit
                }
            }.launchIn(coroutineScope)

        blueFalcon.serviceDiscoveryUpdates
            .onEach { update ->
                when (update.phase) {
                    ServiceDiscoveryPhase.ServicesDiscovered -> {
                        val services = update.peripheral.services.associateBy { it.uuid }
                        servicesOfPeripheral.update {
                            it + (update.peripheral.uuid to services)
                        }

                        listOfNotNull(services[SERVICE_UUID], services[DEVICE_INFORMATION_UUID]).forEach { service ->
                            blueFalcon.discoverCharacteristics(update.peripheral, service)
                        }
                    }

                    ServiceDiscoveryPhase.CharacteristicsDiscovered -> {
                        val characteristics = update.peripheral.characteristics.associateBy { it.uuid }
                        characteristicsOfServicePerPeripheral.update {
                            it + (update.peripheral.uuid to it[update.peripheral.uuid].orEmpty() + characteristics)
                        }
                        update.service?.let { service ->
                            servicesWithCharacteristics.update {
                                it + (update.peripheral.uuid to it[update.peripheral.uuid].orEmpty() + service.uuid)
                            }
                        }
                    }
                }
            }.launchIn(coroutineScope)
    }

    val peripherals =
        combine(
            blueFalcon.peripherals,
            peripheralIsConnected,
            servicesOfPeripheral,
            characteristicsOfServicePerPeripheral,
            servicesWithCharacteristics,
        ) { peripherals, isConnected, services, characteristics, discovered ->
            peripherals.map { peripheral ->
                Peripheral(
                    peripheral.name,
                    peripheral.uuid,
                    isConnected[peripheral.uuid] ?: false,
                    services[peripheral.uuid].orEmpty(),
                    characteristics[peripheral.uuid].orEmpty(),
                    peripheral,
                    discovered[peripheral.uuid].orEmpty(),
                )
            }
        }

    fun startScan() {
        isScanning.value = true
        coroutineScope.launch {
            blueFalcon.scan(filters = listOf(getServiceFilter()))
        }
    }

    fun stopScan() {
        isScanning.value = false
        peripheralIsConnected.update { emptyMap() }
        servicesOfPeripheral.update { emptyMap() }
        characteristicsOfServicePerPeripheral.update { emptyMap() }
        servicesWithCharacteristics.update { emptyMap() }
        coroutineScope.launch {
            blueFalcon.stopScanning()
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    suspend fun sendData(messages: List<Message>, peripheral: Peripheral) {
        sendMutex.withLock {
            val data = convert(messages)
            val characteristic = peripheral.characteristics[CHARACTERISTIC_UUID]
            checkNotNull(characteristic) { "Characteristic $CHARACTERISTIC_UUID not found" }
            for (chunk in data) {
                retryWhen(condition = { cause, attempt ->
                    println("Failed to write data to characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid} attempt $attempt: $cause")
                    attempt < 3
                }) {
                    println("Writing data to characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid}: ${chunk.toHexString()}")
                    writeChunkOrThrow(peripheral, characteristic, chunk)
                }
            }
        }
    }

    suspend fun sendDataStream(frameBuffer: UByteArray, peripheral: Peripheral) {
        println("Sending data stream to peripheral ${peripheral.uuid}")
        sendMutex.withLock {
            val characteristic = peripheral.characteristics[CHARACTERISTIC_UUID]
            checkNotNull(characteristic) { "Characteristic $CHARACTERISTIC_UUID not found" }
            frameBuffer.asList().chunked(16).forEachIndexed { index, chunk ->
                retryWhen(condition = { cause, attempt ->
                    println("Failed to write data to characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid} attempt $attempt: $cause")
                    attempt < 3
                }) {
                    val data = (listOf(index.toUByte()) + chunk)
                    val dataWithPadding = data + List(17 - data.size) { 0.toUByte() }

                    writeChunkOrThrow(
                        peripheral,
                        characteristic,
                        dataWithPadding.toUByteArray().asByteArray(),
                    )
                }
            }
        }
    }

    /**
     * Sends a program to the badge and waits for the badge to report on it. Frames are held back meanwhile,
     * because the badge would show them instead of the program.
     */
    suspend fun sendProgram(
        wasm: ByteArray,
        peripheral: Peripheral,
        onProgress: (Float) -> Unit = {},
    ): UploadResult {
        val characteristic =
            peripheral.characteristics[CHARACTERISTIC_UUID] ?: return UploadResult.Failed("The badge is not connected.")
        val link =
            object : ProgramLink {
                override suspend fun write(packet: ByteArray) = writeChunkOrThrow(peripheral, characteristic, packet)

                override suspend fun readReport(): String? = readReportText(peripheral)
            }
        return sendMutex.withLock {
            try {
                uploadProgram(wasm, link, onProgress = onProgress)
            } catch (cause: RuntimeException) {
                if (cause is CancellationException) throw cause
                UploadResult.Failed("Sending failed: the connection to the badge was lost.")
            }
        }
    }

    /**
     * Asks the badge what it does with its program, between two frames.
     *
     * Android discovers the services one after the other, so a peripheral whose characteristics are not
     * all there yet has not said whether its firmware reports on programs: that is [BadgeReport.NotRead]
     * until the Device Information service is in, and [BadgeReport.Unsupported] only once it is and the
     * characteristic is missing.
     */
    suspend fun readProgramReport(peripheral: Peripheral): BadgeReport {
        if (peripheral.characteristics[SOFTWARE_REVISION_UUID] == null) {
            return if (peripheral.characteristicsDiscovered) BadgeReport.Unsupported else BadgeReport.NotRead
        }
        val text = sendMutex.withLock { readReportText(peripheral) } ?: return BadgeReport.Unanswered
        return parseProgramReport(text)?.let { BadgeReport.Line(it.stage, it.crc) } ?: BadgeReport.Unsupported
    }

    /**
     * Reads the Software Revision String of the badge, without taking [sendMutex]: the caller holds it.
     * The characteristic of the last service discovery is the one the engine accepts.
     */
    private suspend fun readReportText(peripheral: Peripheral): String? {
        val known = peripheral.characteristics[SOFTWARE_REVISION_UUID] ?: return null
        val current = peripheral.peripheral.characteristics.firstOrNull { it.uuid == known.uuid } ?: known
        return try {
            withTimeoutOrNull(3.seconds) {
                (blueFalcon.readCharacteristic(peripheral.peripheral, current) as? CharacteristicReadResult.Success)?.value?.decodeToString()
            }
        } catch (cause: RuntimeException) {
            if (cause is CancellationException) throw cause
            null
        }
    }

    private suspend fun writeChunkOrThrow(
        peripheral: Peripheral,
        characteristic: BluetoothCharacteristic,
        payload: ByteArray,
    ) {
        // Android discovers the services twice per connection and then only accepts the objects of the
        // last time. They equal the earlier ones, so the flows above never pass them on.
        val current = peripheral.peripheral.characteristics.firstOrNull { it.uuid == characteristic.uuid } ?: characteristic
        val result =
            withTimeoutOrNull(5.seconds) {
                blueFalcon.writeCharacteristic(
                    peripheral.peripheral,
                    current,
                    payload,
                    writeType = CharacteristicWriteType.WithoutResponse,
                )
            }
                ?: throw RuntimeException(
                    "Timeout writing data to characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid}",
                )

        when (result) {
            CharacteristicWriteResult.Sent -> Unit
            CharacteristicWriteResult.Unsupported -> {
                // Fallback for engines that have not yet implemented the structured write overload.
                withTimeoutOrNull(5.seconds) {
                    blueFalcon.writeCharacteristic(
                        peripheral.peripheral,
                        current,
                        payload,
                        writeType = 1,
                    )
                }
                    ?: throw RuntimeException(
                        "Timeout writing data to characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid}",
                    )
            }
            CharacteristicWriteResult.Backpressured ->
                throw RuntimeException(
                    "BLE write backpressured for characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid}",
                )
            CharacteristicWriteResult.Disconnected ->
                throw RuntimeException(
                    "Peripheral ${peripheral.uuid} disconnected while writing characteristic $CHARACTERISTIC_UUID",
                )
            is CharacteristicWriteResult.PayloadTooLarge ->
                throw RuntimeException(
                    "Payload too large (${payload.size} > ${result.maximumLength}) for characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid}",
                )
            is CharacteristicWriteResult.Failed ->
                throw RuntimeException(
                    "Failed to write data to characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid}: ${result.cause}",
                    result.cause,
                )
        }
    }
}
