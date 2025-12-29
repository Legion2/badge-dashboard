package io.github.legion2.badge_dashboard.sensors

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class OrientationSensorStub : OrientationSensor {
    override val orientationFlow: Flow<Triple<Float, Float, Float>> = emptyFlow()
}