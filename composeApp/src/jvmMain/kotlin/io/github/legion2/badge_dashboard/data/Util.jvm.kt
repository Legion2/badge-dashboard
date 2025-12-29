package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.ServiceFilter
import dev.bluefalcon.Uuid
import kotlin.uuid.toJavaUuid

actual fun uuidFromString(uuid: String): Uuid = Uuid.parse(uuid)

internal actual fun getServiceFilter(): ServiceFilter =
    ServiceFilter(
        serviceUuids = listOf(SERVICE_UUID.toJavaUuid()),
    )
