package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.ServiceFilter
import dev.bluefalcon.Uuid

actual fun uuidFromString(uuid: String): Uuid {
    return Uuid.UUIDWithString(uuid)
}

internal actual fun getServiceFilter(): ServiceFilter {
    return ServiceFilter(
        serviceUuids = listOf(SERVICE_UUID)
    )
}