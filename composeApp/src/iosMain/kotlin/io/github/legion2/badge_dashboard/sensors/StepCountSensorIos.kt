package io.github.legion2.badge_dashboard.sensors

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import platform.CoreMotion.CMPedometer

class StepCountSensorIos : StepCountSensor {
    private val pedometer = CMPedometer()

    override fun getStepCount(): Flow<Int> = flow {
        // iOS implementation would go here
        // This is a placeholder that emits 0
        emit(0)
    }
}