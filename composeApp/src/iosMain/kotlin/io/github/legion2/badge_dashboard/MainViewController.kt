package io.github.legion2.badge_dashboard

import androidx.compose.ui.window.ComposeUIViewController
import dev.bluefalcon.ApplicationContext
import io.github.legion2.badge_dashboard.data.NSUserDefaultsPersistentConfig
import io.github.legion2.badge_dashboard.sensors.OrientationSensorStub
import io.github.legion2.badge_dashboard.sensors.StepCountSensorIos
import org.koin.compose.KoinContext
import org.koin.dsl.module

fun MainViewController() = ComposeUIViewController {
    // Initialize Koin for iOS (once per process). Safe to call multiple times in practice if guarded by platform.
    val orientationSensor = OrientationSensorStub()
    val stepCountSensor = StepCountSensorIos()
    val config = NSUserDefaultsPersistentConfig(GlobalCoroutineScope)
    val applicationContext: ApplicationContext = provideIOSApplicationContext()

    // iOS doesn't require additional premade bindings, keep empty module for symmetry
    val premade = module { }

    val koinApp = initKoin(
        premade,
        orientationSensor,
        stepCountSensor,
        config,
        applicationContext,
        GlobalCoroutineScope,
    )

    KoinContext(koinApp.koin) {
        App()
    }
}
