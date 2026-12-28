package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.core.BlueFalconEngine
import dev.bluefalcon.core.BluetoothCharacteristic
import dev.bluefalcon.core.BluetoothPeripheral
import dev.bluefalcon.core.CharacteristicWriteResult
import dev.bluefalcon.core.CharacteristicWriteType
import dev.bluefalcon.engine.macos.jvm.MacosJvmBluetoothCharacteristic
import dev.bluefalcon.engine.macos.jvm.MacosJvmBluetoothCharacteristic.Companion.PROPERTY_WRITE_NO_RESPONSE
import dev.bluefalcon.engine.macos.jvm.MacosJvmEngine

/**
 * [MacosJvmEngine] with typed writes. CoreBluetooth silently drops a write without response to a
 * characteristic that does not declare it, so such a write is sent with response instead.
 */
class MacosEngine(private val engine: MacosJvmEngine = MacosJvmEngine()) : BlueFalconEngine by engine {
    override suspend fun writeCharacteristic(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        value: ByteArray,
        writeType: CharacteristicWriteType,
    ): CharacteristicWriteResult {
        val withoutResponse =
            writeType == CharacteristicWriteType.WithoutResponse && characteristic.supportsWriteWithoutResponse()
        engine.writeCharacteristic(peripheral, characteristic, value, writeType = if (withoutResponse) 1 else null)
        return CharacteristicWriteResult.Sent
    }
}

private fun BluetoothCharacteristic.supportsWriteWithoutResponse(): Boolean =
    this is MacosJvmBluetoothCharacteristic && properties and PROPERTY_WRITE_NO_RESPONSE != 0
