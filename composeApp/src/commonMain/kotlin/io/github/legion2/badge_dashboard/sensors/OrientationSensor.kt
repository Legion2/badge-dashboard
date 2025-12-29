package io.github.legion2.badge_dashboard.sensors

import kotlinx.coroutines.flow.Flow

interface OrientationSensor {
    val orientationFlow: Flow<Triple<Float, Float, Float>>
}