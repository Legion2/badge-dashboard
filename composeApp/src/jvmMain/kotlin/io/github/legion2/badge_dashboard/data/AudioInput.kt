package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.time.Duration.Companion.milliseconds

private const val SAMPLE_RATE_IN_HZ = 16000
private const val NUM_BUFFER_ELEMENTS = 2048

private val audioFormat = AudioFormat(SAMPLE_RATE_IN_HZ.toFloat(), 16, 1, true, false)
private val lineInfo = DataLine.Info(TargetDataLine::class.java, audioFormat)

private enum class Capture { NotStarted, Silent, Hearing }

class AudioInputImpl :
    KoinComponent,
    AudioInput {
    private val coroutineScope: CoroutineScope by inject()

    private val capture = MutableStateFlow(Capture.NotStarted)

    private val audioFlow =
        flow {
            val line = AudioSystem.getLine(lineInfo) as TargetDataLine
            line.open(audioFormat)
            line.start()
            try {
                val bytes = ByteArray(NUM_BUFFER_ELEMENTS * Short.SIZE_BYTES)
                while (currentCoroutineContext().isActive) {
                    val read = line.read(bytes, 0, bytes.size)
                    emit(bytes.toSamples(read))
                }
            } finally {
                line.stop()
                line.close()
            }
        }.retryWhen { _, _ ->
            delay(500.milliseconds)
            true
        }.onEach { samples ->
            // Once sound arrived the microphone works, quiet moments do not take that back
            capture.update { if (it == Capture.Hearing || samples.any { s -> s != 0.toShort() }) Capture.Hearing else Capture.Silent }
        }.flowOn(Dispatchers.IO)

    private val sharedAudioFlow =
        audioFlow.shareIn(
            scope = coroutineScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 0,
        )

    override fun getAudioFlow(): Flow<ShortArray> = sharedAudioFlow

    /** Desktop systems have no permission to query: they ask on first capture. So this reports whether a microphone exists. */
    override fun checkPermission(): Boolean = AudioSystem.isLineSupported(lineInfo)

    override fun getAudioStatus(): String =
        when {
            !checkPermission() -> "No microphone found"
            // macOS hands a process without microphone access a stream of zeros instead of an error
            capture.value == Capture.Silent ->
                "Only silence received. On macOS allow microphone access for this app, or for the " +
                    "terminal or IDE that started it, in System Settings > Privacy & Security > Microphone"
            else -> "Ready (Rate: ${SAMPLE_RATE_IN_HZ}Hz)"
        }

    override fun requestPermission() {
        // The operating system asks on first capture
    }
}

private fun ByteArray.toSamples(length: Int): ShortArray =
    ShortArray(length / Short.SIZE_BYTES).also {
        ByteBuffer.wrap(this, 0, length).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
    }
