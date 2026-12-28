package io.github.legion2.badge_dashboard

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import dev.bluefalcon.core.BlueFalconEngine
import io.github.legion2.badge_dashboard.data.MacosEngine
import dev.bluefalcon.engine.windows.WindowsEngine
import io.github.legion2.badge_dashboard.data.FilePersistentConfig
import io.github.legion2.badge_dashboard.sensors.OrientationSensorStub
import io.github.legion2.badge_dashboard.sensors.StepCountSensorStub
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.dsl.module
import java.io.File

// Application-wide scope, mirroring Android's GlobalCoroutineScope
private val GlobalCoroutineScope = CoroutineScope(
    Dispatchers.Default +
        SupervisorJob() +
        CoroutineName("GlobalCoroutineScope") +
        CoroutineExceptionHandler { _, throwable ->
            System.err.println("Unhandled coroutine exception: $throwable")
        },
)

private val configFile = File(System.getProperty("user.home"), ".badge-dashboard/config.json")

private fun bluetoothEngine(): BlueFalconEngine {
    val os = System.getProperty("os.name").lowercase()
    return when {
        "mac" in os -> MacosEngine()
        "win" in os -> WindowsEngine()
        else -> error("Bluetooth is not supported on $os")
    }
}

fun main() {
    initKoin(
        module { },
        OrientationSensorStub(),
        StepCountSensorStub(),
        FilePersistentConfig(configFile),
        bluetoothEngine(),
        GlobalCoroutineScope,
    )

    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Badge Dashboard",
        ) {
            App()
        }
    }
}
