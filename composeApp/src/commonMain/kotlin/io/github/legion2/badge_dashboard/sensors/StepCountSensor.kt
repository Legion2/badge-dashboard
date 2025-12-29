package io.github.legion2.badge_dashboard.sensors

import kotlinx.coroutines.flow.Flow

interface StepCountSensor {
    fun getStepCount(): Flow<Int>
}