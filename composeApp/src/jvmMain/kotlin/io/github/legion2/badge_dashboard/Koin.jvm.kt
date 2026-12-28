package io.github.legion2.badge_dashboard

import io.github.legion2.badge_dashboard.data.AudioInput
import io.github.legion2.badge_dashboard.data.AudioInputImpl
import io.github.legion2.badge_dashboard.service.Service
import org.koin.core.module.Module
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

actual fun platformModule(): Module =
    module {
        // Streaming runs in the app process itself, there is no background service to start
        single<Service> { object : Service { override fun startService() = Unit } }
        singleOf<AudioInput>(::AudioInputImpl)
    }
