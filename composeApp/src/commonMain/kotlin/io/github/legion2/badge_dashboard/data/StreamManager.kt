package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val targetsConfigKey = "stream_targets"

/** Leaves a connection attempt time to succeed: on Android the next attempt cancels the one before. */
internal class ConnectAttempts(
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val last = mutableMapOf<String, TimeMark>()

    fun mayConnect(uuid: String): Boolean {
        if (last[uuid]?.let { it.elapsedNow() < 5.seconds } == true) return false
        last[uuid] = timeSource.markNow()
        return true
    }

    /** After a connection was lost the next attempt need not wait. */
    fun connected(uuid: String) {
        last -= uuid
    }
}

class StreamManager : KoinComponent {
    private val ble: BLE by inject()
    private val dashboardManager: DashboardManager by inject()
    private val persistentConfig: PersistentConfig by inject()
    private val coroutineScope: CoroutineScope by inject()

    val targets =
        persistentConfig
            .getConfigAsFlow(targetsConfigKey)
            .map { it?.let { Json.decodeFromString<Set<String>>(it) }.orEmpty() }

    suspend fun setTargets(targets: Set<String>) {
        persistentConfig.setConfig(targetsConfigKey, Json.encodeToString(targets))
    }

    /** True while no frames are sent, so that the badge keeps showing the program it was sent. */
    val paused = MutableStateFlow(false)

    /** The badges that frames go to and that are ready to be written to. */
    val connectedTargets: Flow<List<Peripheral>> =
        combine(targets, ble.peripherals) { targets, peripherals ->
            peripherals.filter { it.uuid in targets && it.isConnected && CHARACTERISTIC_UUID in it.characteristics }
        }

    /**
     * Sends [wasm] to the connected badges. Afterwards frames are held back until [paused] is cleared,
     * because the badge shows a frame it is sent instead of its program.
     */
    suspend fun sendProgram(
        wasm: ByteArray,
        onProgress: (Float) -> Unit = {},
    ): UploadResult {
        val badges = connectedTargets.first()
        if (badges.isEmpty()) return UploadResult.Failed("No badge is connected. Select your badge on the Dashboard tab first.")
        val results = badges.map { ble.sendProgram(wasm, it, onProgress) }
        if (results.any { it is UploadResult.Running }) paused.value = true
        return results.firstOrNull { it is UploadResult.Failed } ?: UploadResult.Running
    }

    private val connectAttempts = ConnectAttempts()

    init {
        combine(targets, paused) { targets, paused -> if (paused) emptySet() else targets }
            .transformLatest<Set<String>, Unit> { targets ->
                dashboardManager.dashboard.collect { dashboard ->
                    for (target in targets) {
                        val peripheral = ble.peripherals.first().find { it.uuid == target }
                        if (peripheral != null) {
                            if (!peripheral.isConnected) {
                                if (connectAttempts.mayConnect(peripheral.uuid)) {
                                    println("Connecting to ${peripheral.uuid}")
                                    ble.blueFalcon.connect(peripheral.peripheral)
                                }
                            } else {
                                connectAttempts.connected(peripheral.uuid)
                                if (CHARACTERISTIC_UUID in peripheral.characteristics) {
                                    ble.sendDataStream(dashboard.bitmap, peripheral)
                                }
                            }
                        }
                    }
                    delay(25.milliseconds)
                }
            }.backoff(1.seconds, 100.milliseconds) { cause, backoff ->
                println("Retrying stream after $backoff due to: ${cause.message}")
            }.launchIn(coroutineScope)
    }
}
