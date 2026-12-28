package io.github.legion2.badge_dashboard

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.Foundation.NSLog

// Global application-wide scope for iOS, mirroring Android's GlobalCoroutineScope
val GlobalCoroutineScope = CoroutineScope(
    Dispatchers.Default +
            SupervisorJob() +
            CoroutineName("GlobalCoroutineScope") +
            CoroutineExceptionHandler { _, throwable ->
                NSLog("Unhandled coroutine exception: %@", throwable.message ?: "unknown")
            }
)
