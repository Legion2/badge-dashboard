package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.ApplicationContext
import dev.bluefalcon.BlueFalcon
import dev.bluefalcon.BlueFalconDelegate
import dev.bluefalcon.BluetoothCharacteristic
import dev.bluefalcon.BluetoothPeripheral
import dev.bluefalcon.BluetoothService
import dev.bluefalcon.Uuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Duration.Companion.seconds

internal val SERVICE_UUID = uuidFromString("0000FEE0-0000-1000-8000-00805F9B34FB")
internal val CHARACTERISTIC_UUID = uuidFromString("0000FEE1-0000-1000-8000-00805F9B34FB")

data class Peripheral(
    val name: String?,
    val uuid: String,
    val isConnected: Boolean,
    val services: Map<Uuid, BluetoothService>,
    val characteristics: Map<Uuid, BluetoothCharacteristic>,
    val peripheral: BluetoothPeripheral,
)

class BLE: KoinComponent {
    private val applicationContext: ApplicationContext by inject()

    val isScanning = MutableStateFlow(false)
    private val sendMutex = Mutex()

    private val peripheralIsConnected = MutableStateFlow(emptyMap<String, Boolean>())
    private val servicesOfPeripheral =
        MutableStateFlow(emptyMap<String, Map<Uuid, BluetoothService>>())
    private val characteristicsOfServicePerPeripheral =
        MutableStateFlow(emptyMap<String, Map<Uuid, BluetoothCharacteristic>>())

    val blueFalcon = BlueFalcon(log = null, applicationContext).also {
        val delegate = object : BlueFalconDelegate {

            override fun didConnect(bluetoothPeripheral: BluetoothPeripheral) {
                super.didConnect(bluetoothPeripheral)
                peripheralIsConnected.update {
                    it + (bluetoothPeripheral.uuid to true)
                }
                it.discoverServices(bluetoothPeripheral, serviceUUIDs = listOf(SERVICE_UUID))
            }

            override fun didDisconnect(bluetoothPeripheral: BluetoothPeripheral) {
                super.didDisconnect(bluetoothPeripheral)
                peripheralIsConnected.update {
                    it + (bluetoothPeripheral.uuid to false)
                }
            }

            override fun didDiscoverServices(bluetoothPeripheral: BluetoothPeripheral) {
                super.didDiscoverServices(bluetoothPeripheral)
                servicesOfPeripheral.update {
                    it + (bluetoothPeripheral.uuid to bluetoothPeripheral.services)
                }

                val service = bluetoothPeripheral.services[SERVICE_UUID]
                if (service != null) {
                    it.discoverCharacteristics(bluetoothPeripheral, service)
                }
            }

            override fun didDiscoverCharacteristics(bluetoothPeripheral: BluetoothPeripheral) {
                super.didDiscoverCharacteristics(bluetoothPeripheral)
                characteristicsOfServicePerPeripheral.update {
                    it + (bluetoothPeripheral.uuid to bluetoothPeripheral.characteristics)
                }
            }
        }
        it.delegates.add(delegate)
    }

    val peripherals =
        combine(
            blueFalcon.peripherals,
            peripheralIsConnected,
            servicesOfPeripheral,
            characteristicsOfServicePerPeripheral
        ) { peripherals, isConnected, services, characteristics ->
            peripherals.map { peripheral ->
                Peripheral(
                    peripheral.name,
                    peripheral.uuid,
                    isConnected[peripheral.uuid] ?: false,
                    services[peripheral.uuid].orEmpty(),
                    characteristics[peripheral.uuid].orEmpty(),
                    peripheral
                )
            }
        }

    fun startScan() {
        blueFalcon.scan(filters = getServiceFilter())
        isScanning.value = true
    }

    fun stopScan() {
        blueFalcon.stopScanning()
        isScanning.value = false
        peripheralIsConnected.update { emptyMap() }
        servicesOfPeripheral.update { emptyMap() }
        characteristicsOfServicePerPeripheral.update { emptyMap() }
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
                    withTimeoutOrNull(5.seconds) {
                        blueFalcon.writeCharacteristicWithoutEncoding(
                            peripheral.peripheral,
                            characteristic,
                            chunk
                        )
                    }
                        ?: throw RuntimeException("Timeout writing data to characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid}")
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

                    withTimeoutOrNull(5.seconds) {
                        blueFalcon.writeCharacteristicWithoutEncoding(
                            peripheral.peripheral,
                            characteristic,
                            dataWithPadding.toUByteArray().asByteArray()
                        )
                    }
                        ?: throw RuntimeException("Timeout writing data to characteristic $CHARACTERISTIC_UUID on peripheral ${peripheral.uuid}")
                }
            }
        }
    }
}

private suspend fun BlueFalcon.writeCharacteristicWithoutEncoding(
    bluetoothPeripheral: BluetoothPeripheral,
    characteristic: BluetoothCharacteristic,
    data: ByteArray,
) {
    coroutineScope {
        val deferred = CompletableDeferred<Unit>()

        val delegate = object : BlueFalconDelegate {
            override fun didWriteCharacteristic(
                bluetoothPeripheral2: BluetoothPeripheral,
                characteristic2: BluetoothCharacteristic,
                success: Boolean
            ) {
                if (bluetoothPeripheral.uuid != bluetoothPeripheral2.uuid) return
                if (characteristic.uuid != characteristic2.uuid) return

                if (success) {
                    deferred.complete(Unit)
                } else {
                    deferred.completeExceptionally(RuntimeException("Failed to write data to characteristic ${characteristic.uuid} on peripheral ${bluetoothPeripheral.uuid}"))
                }
            }
        }
        try {
            delegates.add(delegate)
            writeCharacteristicWithoutEncoding(
                bluetoothPeripheral,
                characteristic,
                data,
                writeType = 1
            )
            deferred.await()
        } finally {
            delegates.remove(delegate)
        }
    }
}
