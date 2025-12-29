package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val targetsConfigKey = "stream_targets"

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

    init {
        targets
            .transformLatest<Set<String>, Unit> { targets ->
                dashboardManager.dashboard.collect { dashboard ->
                    for (target in targets) {
                        val peripheral = ble.peripherals.first().find { it.uuid == target }
                        if (peripheral != null) {
                            if (!peripheral.isConnected) {
                                println("Connecting to ${peripheral.uuid}")
                                ble.blueFalcon.connect(peripheral.peripheral)
                            } else if (CHARACTERISTIC_UUID in peripheral.characteristics) {
                                ble.sendDataStream(dashboard.bitmap, peripheral)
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
