package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.core.BlueFalconEngine
import dev.bluefalcon.core.BluetoothCharacteristic
import dev.bluefalcon.core.BluetoothPeripheral
import dev.bluefalcon.core.CharacteristicWriteResult
import dev.bluefalcon.core.CharacteristicWriteType
import dev.bluefalcon.engine.macos.jvm.MacosJvmBluetoothCharacteristic
import dev.bluefalcon.engine.macos.jvm.MacosJvmBluetoothCharacteristic.Companion.PROPERTY_WRITE_NO_RESPONSE
import dev.bluefalcon.engine.macos.jvm.MacosJvmEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlin.time.TimeSource.Monotonic.ValueTimeMark

// Measured against the badge: CoreBluetooth drops writes without response beyond roughly
// 120 per second, and a write with response takes about 65 ms.
private val WITHOUT_RESPONSE_INTERVAL = 8.milliseconds
private val WITH_RESPONSE_INTERVAL = 70.milliseconds

/**
 * [MacosJvmEngine] with typed, paced writes. CoreBluetooth silently drops a write without response
 * to a characteristic that does not declare it, so such a write is sent with response instead.
 */
class MacosEngine(private val engine: MacosJvmEngine = MacosJvmEngine()) : BlueFalconEngine by engine {
    private val nextWrite = MutableStateFlow(TimeSource.Monotonic.markNow())

    override suspend fun writeCharacteristic(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        value: ByteArray,
        writeType: CharacteristicWriteType,
    ): CharacteristicWriteResult {
        val withoutResponse =
            writeType == CharacteristicWriteType.WithoutResponse && characteristic.supportsWriteWithoutResponse()
        awaitTurn(if (withoutResponse) WITHOUT_RESPONSE_INTERVAL else WITH_RESPONSE_INTERVAL)
        engine.writeCharacteristic(peripheral, characteristic, value, writeType = if (withoutResponse) 1 else null)
        return CharacteristicWriteResult.Sent
    }

    /**
     * The engine reports neither write completion nor readiness, so the only way not to
     * outrun the link is to space the writes out. Suspending here is what slows the sender down.
     */
    private suspend fun awaitTurn(interval: Duration) {
        val turn = nextWrite.reserve(interval)
        delay(-turn.elapsedNow())
    }
}

/** Claims the next free slot and returns when it starts. */
private fun MutableStateFlow<ValueTimeMark>.reserve(interval: Duration): ValueTimeMark =
    updateAndGet { maxOf(it, TimeSource.Monotonic.markNow()) + interval } - interval

private fun BluetoothCharacteristic.supportsWriteWithoutResponse(): Boolean =
    this is MacosJvmBluetoothCharacteristic && properties and PROPERTY_WRITE_NO_RESPONSE != 0
