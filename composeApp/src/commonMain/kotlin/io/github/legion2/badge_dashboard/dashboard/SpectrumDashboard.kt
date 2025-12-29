package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.AudioInput
import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.asFlowOfChunks
import io.github.legion2.badge_dashboard.render.Renderer
import io.github.legion2.badge_dashboard.render.compute16BinFFT
import io.github.legion2.badge_dashboard.render.drawFftBars
import io.github.legion2.badge_dashboard.render.renderToBitMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SpectrumDashboard(
    private val audioInput: AudioInput,
) : Dashboard {
    override val name: String = "dashboardSpectrum"
    override val displayName: String = "Audio Spectrum"

    override val content: Flow<FullScreenBitMap> =
        audioInput.getAudioFlow().asFlowOfChunks(512).map { audioData ->
            val renderer =
                Renderer(
                    width = 48,
                    height = 11,
                )
            val binAmps = compute16BinFFT(audioData, sampleRate = 16000)
            renderer.drawFftBars(binAmps)
            renderer.renderToBitMap()
        }
}
