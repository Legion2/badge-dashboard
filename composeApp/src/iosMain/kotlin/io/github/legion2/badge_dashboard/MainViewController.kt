package io.github.legion2.badge_dashboard

import androidx.compose.ui.window.ComposeUIViewController
import dev.bluefalcon.engine.ios.IosEngine
import io.github.legion2.badge_dashboard.data.NSUserDefaultsPersistentConfig
import io.github.legion2.badge_dashboard.sensors.OrientationSensorStub
import io.github.legion2.badge_dashboard.sensors.StepCountSensorIos
import org.koin.dsl.module

fun MainViewController() = ComposeUIViewController {
    // Initialize Koin for iOS (once per process). Safe to call multiple times in practice if guarded by platform.
    val orientationSensor = OrientationSensorStub()
    val stepCountSensor = StepCountSensorIos()
    val config = NSUserDefaultsPersistentConfig(GlobalCoroutineScope)

    // iOS doesn't require additional premade bindings, keep empty module for symmetry
    val premade = module { }

    initKoin(
        premade,
        orientationSensor,
        stepCountSensor,
        config,
        IosEngine(),
        GlobalCoroutineScope,
    )

    App()
}
