package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.core.BlueFalconEngine
import dev.bluefalcon.core.BluetoothCharacteristic
import dev.bluefalcon.core.BluetoothCharacteristicDescriptor
import dev.bluefalcon.core.BluetoothManagerState
import dev.bluefalcon.core.BluetoothPeripheral
import dev.bluefalcon.core.BluetoothPeripheralState
import dev.bluefalcon.core.BluetoothService
import dev.bluefalcon.core.BluetoothSocket
import dev.bluefalcon.core.CharacteristicNotification
import dev.bluefalcon.core.CharacteristicWriteResult
import dev.bluefalcon.core.CharacteristicWriteType
import dev.bluefalcon.core.ConnectionPriority
import dev.bluefalcon.core.ConnectionStateUpdate
import dev.bluefalcon.core.ServiceDiscoveryUpdate
import dev.bluefalcon.core.ServiceFilter
import dev.bluefalcon.core.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

data class RecordedWrite(
    val peripheralUuid: String,
    val characteristicUuid: Uuid,
    val payload: ByteArray,
    val writeType: CharacteristicWriteType?,
    val legacyWriteType: Int?,
)

class FakeBluetoothCharacteristic(
    override val uuid: Uuid,
    override val name: String? = null,
    override val service: BluetoothService? = null,
) : BluetoothCharacteristic {
    override val value: ByteArray? = null
    override val notifications: SharedFlow<ByteArray> = MutableSharedFlow()
    override val descriptors: List<BluetoothCharacteristicDescriptor> = emptyList()
    override val isNotifying: Boolean = false
}

class FakeBluetoothService(
    override val uuid: Uuid,
    override val name: String? = null,
    override val characteristics: List<BluetoothCharacteristic> = emptyList(),
) : BluetoothService

class FakeBluetoothPeripheral(
    override val name: String?,
    override val uuid: String,
    override val rssi: Float? = -50f,
    override val mtuSize: Int? = 23,
    override var services: List<BluetoothService> = emptyList(),
    override var characteristics: List<BluetoothCharacteristic> = emptyList(),
) : BluetoothPeripheral

class FakeBlueFalconEngine(
    override val scope: CoroutineScope,
) : BlueFalconEngine {
    val peripheralsFlow = MutableStateFlow<Set<BluetoothPeripheral>>(emptySet())
    override val peripherals: StateFlow<Set<BluetoothPeripheral>> = peripheralsFlow.asStateFlow()

    val managerStateFlow = MutableStateFlow(BluetoothManagerState.Ready)
    override val managerState: StateFlow<BluetoothManagerState> = managerStateFlow.asStateFlow()

    private val _characteristicNotifications = MutableSharedFlow<CharacteristicNotification>()
    override val characteristicNotifications: SharedFlow<CharacteristicNotification> =
        _characteristicNotifications.asSharedFlow()

    val connectionStateUpdatesFlow = MutableSharedFlow<ConnectionStateUpdate>(extraBufferCapacity = 16)
    override val connectionStateUpdates: SharedFlow<ConnectionStateUpdate> =
        connectionStateUpdatesFlow.asSharedFlow()

    val serviceDiscoveryUpdatesFlow = MutableSharedFlow<ServiceDiscoveryUpdate>(extraBufferCapacity = 16)
    override val serviceDiscoveryUpdates: SharedFlow<ServiceDiscoveryUpdate> =
        serviceDiscoveryUpdatesFlow.asSharedFlow()

    private val _isScanning = MutableStateFlow(false)
    override val isScanning: Boolean
        get() = _isScanning.value

    private val _scanFiltersHistory = MutableStateFlow<List<List<ServiceFilter>>>(emptyList())
    val scanFiltersHistory: List<List<ServiceFilter>>
        get() = _scanFiltersHistory.value

    private val _stopScanningCalls = MutableStateFlow(0)
    val stopScanningCalls: Int
        get() = _stopScanningCalls.value

    private val _connectedUuids = MutableStateFlow<List<String>>(emptyList())
    val connectedUuids: List<String>
        get() = _connectedUuids.value

    private val _discoveredServiceRequests = MutableStateFlow<List<Pair<String, List<Uuid>>>>(emptyList())
    val discoveredServiceRequests: List<Pair<String, List<Uuid>>>
        get() = _discoveredServiceRequests.value

    private val _discoveredCharacteristicRequests = MutableStateFlow<List<Pair<String, Uuid>>>(emptyList())
    val discoveredCharacteristicRequests: List<Pair<String, Uuid>>
        get() = _discoveredCharacteristicRequests.value

    private val _recordedWrites = MutableStateFlow<List<RecordedWrite>>(emptyList())
    val recordedWritesFlow: StateFlow<List<RecordedWrite>> = _recordedWrites.asStateFlow()
    val recordedWrites: List<RecordedWrite>
        get() = _recordedWrites.value

    var writeHandler: suspend (
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        value: ByteArray,
        writeType: CharacteristicWriteType,
    ) -> CharacteristicWriteResult = { _, _, _, _ -> CharacteristicWriteResult.Sent }

    var onConnect: (suspend (BluetoothPeripheral) -> Unit)? = null

    private val states = MutableStateFlow<Map<String, BluetoothPeripheralState>>(emptyMap())

    override suspend fun scan(filters: List<ServiceFilter>) {
        _isScanning.value = true
        _scanFiltersHistory.update { it + listOf(filters) }
    }

    override suspend fun stopScanning() {
        _isScanning.value = false
        _stopScanningCalls.update { it + 1 }
    }

    override fun clearPeripherals() {
        peripheralsFlow.value = emptySet()
    }

    override suspend fun connect(
        peripheral: BluetoothPeripheral,
        autoConnect: Boolean,
    ) {
        _connectedUuids.update { it + peripheral.uuid }
        states.update { it + (peripheral.uuid to BluetoothPeripheralState.Connected) }
        onConnect?.invoke(peripheral)
    }

    override suspend fun disconnect(peripheral: BluetoothPeripheral) {
        states.update { it + (peripheral.uuid to BluetoothPeripheralState.Disconnected) }
        connectionStateUpdatesFlow.emit(
            ConnectionStateUpdate(peripheral, BluetoothPeripheralState.Disconnected),
        )
    }

    override fun connectionState(peripheral: BluetoothPeripheral): BluetoothPeripheralState =
        states.value[peripheral.uuid] ?: BluetoothPeripheralState.Disconnected

    override fun retrievePeripheral(identifier: String): BluetoothPeripheral? =
        peripheralsFlow.value.firstOrNull { it.uuid == identifier }

    override fun requestConnectionPriority(
        peripheral: BluetoothPeripheral,
        priority: ConnectionPriority,
    ) = Unit

    override suspend fun discoverServices(
        peripheral: BluetoothPeripheral,
        serviceUUIDs: List<Uuid>,
    ) {
        _discoveredServiceRequests.update { it + (peripheral.uuid to serviceUUIDs) }
    }

    override suspend fun discoverCharacteristics(
        peripheral: BluetoothPeripheral,
        service: BluetoothService,
        characteristicUUIDs: List<Uuid>,
    ) {
        _discoveredCharacteristicRequests.update { it + (peripheral.uuid to service.uuid) }
    }

    /** What a characteristic answers when it is read. */
    var readHandler: suspend (peripheral: BluetoothPeripheral, characteristic: BluetoothCharacteristic) -> ByteArray? = { _, characteristic -> characteristic.value }

    override suspend fun readCharacteristic(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
    ): ByteArray? = readHandler(peripheral, characteristic)

    override suspend fun writeCharacteristic(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        value: String,
        writeType: Int?,
    ) {
        writeCharacteristic(peripheral, characteristic, value.encodeToByteArray(), writeType)
    }

    override suspend fun writeCharacteristic(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        value: ByteArray,
        writeType: Int?,
    ) {
        _recordedWrites.update {
            it +
                RecordedWrite(
                    peripheralUuid = peripheral.uuid,
                    characteristicUuid = characteristic.uuid,
                    payload = value.copyOf(),
                    writeType = null,
                    legacyWriteType = writeType,
                )
        }
    }

    override suspend fun writeCharacteristic(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        value: ByteArray,
        writeType: CharacteristicWriteType,
    ): CharacteristicWriteResult {
        _recordedWrites.update {
            it +
                RecordedWrite(
                    peripheralUuid = peripheral.uuid,
                    characteristicUuid = characteristic.uuid,
                    payload = value.copyOf(),
                    writeType = writeType,
                    legacyWriteType = null,
                )
        }
        return writeHandler(peripheral, characteristic, value, writeType)
    }

    override suspend fun notifyCharacteristic(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        notify: Boolean,
    ) = Unit

    override suspend fun indicateCharacteristic(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        indicate: Boolean,
    ) = Unit

    override suspend fun readDescriptor(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        descriptor: BluetoothCharacteristicDescriptor,
    ) = Unit

    override suspend fun writeDescriptor(
        peripheral: BluetoothPeripheral,
        descriptor: BluetoothCharacteristicDescriptor,
        value: ByteArray,
    ) = Unit

    override suspend fun changeMTU(
        peripheral: BluetoothPeripheral,
        mtuSize: Int,
    ) = Unit

    override fun refreshGattCache(peripheral: BluetoothPeripheral): Boolean = true

    override suspend fun openL2capChannel(
        peripheral: BluetoothPeripheral,
        psm: Int,
        secure: Boolean,
    ): BluetoothSocket = throw UnsupportedOperationException("L2CAP not used in tests")

    override suspend fun createBond(peripheral: BluetoothPeripheral) = Unit

    override suspend fun removeBond(peripheral: BluetoothPeripheral) = Unit
}

class InMemoryPersistentConfig : PersistentConfig {
    private val store = MutableStateFlow<Map<String, String>>(emptyMap())

    override suspend fun setConfig(
        key: String,
        value: String,
    ) {
        store.update { it + (key to value) }
    }

    override fun getConfig(key: String): String? = store.value[key]

    override fun getConfigAsFlow(key: String): Flow<String?> = store.map { it[key] }

    override suspend fun unsetConfig(key: String) {
        store.update { it - key }
    }

    override suspend fun reset() {
        store.value = emptyMap()
    }
}
