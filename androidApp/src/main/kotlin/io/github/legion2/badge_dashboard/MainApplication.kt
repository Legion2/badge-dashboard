package io.github.legion2.badge_dashboard

import android.app.Application
import android.content.Context
import dev.bluefalcon.engine.android.AndroidEngine
import io.github.legion2.badge_dashboard.data.SharedPreferencesPersistentConfig
import io.github.legion2.badge_dashboard.sensors.OrientationSensorAndroid
import io.github.legion2.badge_dashboard.sensors.StepCountSensorAndroid
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import android.util.Log
import org.koin.core.KoinApplication
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

class MainApplication : Application() {
    lateinit var koin: KoinApplication

    override fun onCreate() {
        super.onCreate()
        val orientationSensor = OrientationSensorAndroid(this)
        val stepCountSensor = StepCountSensorAndroid(this)
        val config = SharedPreferencesPersistentConfig(
            getSharedPreferences(
                "badge_dashboard",
                Application.MODE_PRIVATE
            )
        )
        val context: Context = this
        val premadeModules = module {
            single<Context> { context }
        }
        koin = initKoin(premadeModules, orientationSensor, stepCountSensor, config, AndroidEngine(this, logger = null), GlobalCoroutineScope)
    }
}

val GlobalCoroutineScope = CoroutineScope(
    Dispatchers.Default +
            SupervisorJob() +
            CoroutineName("GlobalCoroutineScope") +
            CoroutineExceptionHandler { _, throwable ->
                Log.e("BadgeDashboard", "Unhandled coroutine exception", throwable)
            }
)
