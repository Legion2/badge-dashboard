package io.github.legion2.badge_dashboard

import io.github.legion2.badge_dashboard.data.AudioInput
import io.github.legion2.badge_dashboard.service.Service
import org.koin.core.module.Module
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

actual fun platformModule(): Module =
    module {
        TODO()
        // singleOf<Service>(::ServiceManagerAndroid)
        // singleOf<AudioInput>(::AudioInputImpl)
    }
