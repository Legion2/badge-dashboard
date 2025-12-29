package io.github.legion2.badge_dashboard

import io.github.legion2.badge_dashboard.data.AudioInput
import org.koin.core.module.Module
import org.koin.core.module.dsl.singleOf
import io.github.legion2.badge_dashboard.data.AudioInputImpl
import io.github.legion2.badge_dashboard.service.Service
import io.github.legion2.badge_dashboard.service.ServiceManagerAndroid
import org.koin.dsl.module

actual fun platformModule(): Module {
    return module {
        singleOf<Service>(::ServiceManagerAndroid)
        singleOf<AudioInput>(::AudioInputImpl)
    }
}
