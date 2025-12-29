package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.ServiceFilter
import dev.bluefalcon.Uuid

actual fun uuidFromString(uuid: String): Uuid = Uuid.parse(uuid)

internal actual fun getServiceFilter(): ServiceFilter =
    ServiceFilter(
        serviceUuids = arrayOf(SERVICE_UUID.toString()),
    )
