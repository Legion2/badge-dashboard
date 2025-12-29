package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class AudioInputImpl : AudioInput {
    override fun getAudioFlow(): Flow<ShortArray> = emptyFlow()

    override fun checkPermission(): Boolean = false

    override fun getAudioStatus(): String = "Audio input not supported on Desktop"

    override fun requestPermission() {
        // No-op: Audio input not supported on Desktop
    }
}
