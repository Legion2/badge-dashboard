package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.flow.Flow

interface AudioInput {
    fun getAudioFlow(): Flow<ShortArray>

    fun checkPermission(): Boolean

    fun getAudioStatus(): String

    fun requestPermission()
}
