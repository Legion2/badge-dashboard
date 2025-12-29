package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNotificationName

fun NSNotificationCenter.observerAsFlow(
    name: NSNotificationName,
    objectRef: Any? = null,
): Flow<NSNotification> = channelFlow {
    val observer = addObserverForName(
        name,
        objectRef,
        null,
    ) {
        launch {
            send(it ?: throw IllegalStateException("notification is null"))
        }
    }
    awaitClose {
        removeObserver(observer)
    }
}
