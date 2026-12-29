package io.github.legion2.badge_dashboard

import dev.bluefalcon.core.BlueFalconEngine
import io.github.legion2.badge_dashboard.data.BLE
import io.github.legion2.badge_dashboard.data.DashboardManager
import io.github.legion2.badge_dashboard.data.PersistentConfig
import io.github.legion2.badge_dashboard.data.ProgramLibrary
import io.github.legion2.badge_dashboard.data.RunStore
import io.github.legion2.badge_dashboard.data.SecretStore
import io.github.legion2.badge_dashboard.data.StreamManager
import io.github.legion2.badge_dashboard.data.platformSecretStore
import io.github.legion2.badge_dashboard.ai.ProgramAssistant
import io.github.legion2.badge_dashboard.sensors.OrientationSensor
import io.github.legion2.badge_dashboard.sensors.StepCountSensor
import kotlinx.coroutines.CoroutineScope
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

expect fun platformModule(): Module

fun initKoin(
    premadeModules: Module,
    orientationSensor: OrientationSensor,
    stepCountSensor: StepCountSensor,
    config: PersistentConfig,
    blueFalconEngine: BlueFalconEngine,
    coroutineScope: CoroutineScope,
): KoinApplication {
    val modules = module {
        single { coroutineScope }
        single { orientationSensor }
        single { stepCountSensor }
        single { config }
        single { blueFalconEngine }
        singleOf(::BLE)
        singleOf(::ProgramLibrary)
        singleOf(::RunStore)
        singleOf(::DashboardManager)
        singleOf(::StreamManager)
        single<SecretStore> { platformSecretStore(config) }
        single { ProgramAssistant() }
    }

    return startKoin {
        modules(premadeModules, modules, platformModule())
    }
}