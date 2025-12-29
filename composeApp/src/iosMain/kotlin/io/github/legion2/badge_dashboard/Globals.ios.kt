package io.github.legion2.badge_dashboard

import dev.bluefalcon.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.Foundation.NSLog
import platform.UIKit.UIApplication

// Global application-wide scope for iOS, mirroring Android's GlobalCoroutineScope
val GlobalCoroutineScope = CoroutineScope(
    Dispatchers.Default +
            SupervisorJob() +
            CoroutineName("GlobalCoroutineScope") +
            CoroutineExceptionHandler { _, throwable ->
                NSLog("Unhandled coroutine exception: %@", throwable.message ?: "unknown")
            }
)

// Helper to provide BlueFalcon ApplicationContext on iOS
internal fun provideIOSApplicationContext(): ApplicationContext = UIApplication.sharedApplication()
