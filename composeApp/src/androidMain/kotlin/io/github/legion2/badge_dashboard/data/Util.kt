@file:JvmName("UtilJVM")
package io.github.legion2.badge_dashboard.data

import android.os.ParcelUuid
import dev.bluefalcon.ServiceFilter
import dev.bluefalcon.Uuid
import kotlin.uuid.toJavaUuid

actual fun uuidFromString(uuid: String): Uuid {
    return Uuid.parse(uuid)
}

internal actual fun getServiceFilter(): ServiceFilter {
    return ServiceFilter(
        serviceUuids = listOf(
            ParcelUuid(SERVICE_UUID.toJavaUuid())
        )
    )
}