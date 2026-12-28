package io.github.legion2.badge_dashboard.sensors

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

// A desktop has neither sensor
class OrientationSensorStub : OrientationSensor {
    override val orientationFlow: Flow<Triple<Float, Float, Float>> = emptyFlow()
}

class StepCountSensorStub : StepCountSensor {
    override fun getStepCount(): Flow<Int> = flowOf(0)
}
