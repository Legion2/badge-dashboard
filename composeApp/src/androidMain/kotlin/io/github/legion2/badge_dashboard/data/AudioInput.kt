package io.github.legion2.badge_dashboard.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import androidx.core.app.ActivityCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.isActive
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Duration.Companion.milliseconds

private const val SAMPLE_RATE_IN_HZ = 16000
private const val RECORDER_CHANNELS = AudioFormat.CHANNEL_IN_MONO
private const val RECORDER_AUDIO_ENCODING = AudioFormat.ENCODING_PCM_16BIT
private const val RECORDER_AUDIO_SOURCE = android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION
private const val NUM_BUFFER_ELEMENTS = 2048

class AudioInputImpl :
    KoinComponent,
    AudioInput {
    private val androidContext: Context by inject()
    private val coroutineScope: CoroutineScope by inject()

    private val audioFormat =
        AudioFormat
            .Builder()
            .apply {
                setEncoding(RECORDER_AUDIO_ENCODING)
                setChannelMask(RECORDER_CHANNELS)
                setSampleRate(SAMPLE_RATE_IN_HZ)
            }.build()

    private fun getMinBufferSize(): Int {
        when (
            val minBufferSize =
                AudioRecord.getMinBufferSize(
                    SAMPLE_RATE_IN_HZ,
                    RECORDER_CHANNELS,
                    RECORDER_AUDIO_ENCODING,
                )
        ) {
            AudioRecord.ERROR -> throw IllegalStateException("unable to query the audio hardware for its input properties")

            AudioRecord.ERROR_BAD_VALUE -> throw IllegalArgumentException(
                "recording parameters are not supported by the audio hardware, or an invalid parameter was passed",
            )

            else -> return minBufferSize
        }
    }

    private fun createAudioRecord(): AudioRecord {
        if (ActivityCompat.checkSelfPermission(
                androidContext,
                Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            throw RuntimeException("RECORD_AUDIO permission not granted")
        }

        val recorder =
            AudioRecord
                .Builder()
                .apply {
                    setAudioFormat(audioFormat)
                    setBufferSizeInBytes(getMinBufferSize() * 4)
                    setAudioSource(RECORDER_AUDIO_SOURCE)
                }.build()

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            throw IllegalStateException("AudioRecord not initialized")
        }
        return recorder
    }

    private val audioFlow =
        flow {
            while (currentCoroutineContext().isActive) {
                try {

                    val recorder = createAudioRecord()
                    recorder.startRecording()
                    try {
                        val buffer = ShortArray(NUM_BUFFER_ELEMENTS)
                        while (currentCoroutineContext().isActive) {
                            val data = recorder.read(buffer)
                            emit(data)
                            if (data.isEmpty()) {
                                delay(50.milliseconds)
                            }
                        }
                    } finally {
                        recorder.stop()
                        recorder.release()
                    }
                } catch (e: Exception) {
                    // Wait a bit before retrying
                    delay(500.milliseconds)
                }
            }
        }.flowOn(Dispatchers.IO).filter { it.isNotEmpty() }

    private fun AudioRecord.read(buffer: ShortArray): ShortArray {
        when (val status = read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)) {
            AudioRecord.ERROR -> throw IllegalStateException()
            AudioRecord.ERROR_INVALID_OPERATION -> throw IllegalStateException("AudioRecord not initialized correctly")
            AudioRecord.ERROR_BAD_VALUE -> throw IllegalArgumentException("AudioRecord bad value")
            AudioRecord.ERROR_DEAD_OBJECT -> throw IllegalStateException("AudioRecord is not valid anymore")
            in Int.MIN_VALUE..-1 -> throw IllegalStateException("AudioRecord unknown status: $status")
            else -> return buffer.copyOfRange(0, status)
        }
    }

    private val sharedAudioFlow =
        audioFlow.shareIn(
            scope = coroutineScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 0,
        )

    override fun getAudioFlow(): Flow<ShortArray> = sharedAudioFlow

    override fun checkPermission(): Boolean =
        ActivityCompat.checkSelfPermission(
            androidContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    override fun getAudioStatus(): String {
        return try {
            if (!checkPermission()) {
                return "Permission not granted"
            }

            val minBufferSize =
                AudioRecord.getMinBufferSize(
                    SAMPLE_RATE_IN_HZ,
                    RECORDER_CHANNELS,
                    RECORDER_AUDIO_ENCODING,
                )

            when (minBufferSize) {
                AudioRecord.ERROR -> {
                    "Error: Unable to query audio hardware"
                }

                AudioRecord.ERROR_BAD_VALUE -> {
                    "Error: Recording parameters not supported"
                }

                else -> {
                    // Try to create an AudioRecord instance to verify it works
                    try {
                        val testRecorder =
                            AudioRecord
                                .Builder()
                                .apply {
                                    setAudioFormat(audioFormat)
                                    setBufferSizeInBytes(minBufferSize * 4)
                                    setAudioSource(RECORDER_AUDIO_SOURCE)
                                }.build()

                        val status =
                            when (testRecorder.state) {
                                AudioRecord.STATE_INITIALIZED -> "Ready (Buffer: ${minBufferSize * 4} bytes, Rate: ${SAMPLE_RATE_IN_HZ}Hz)"
                                else -> "Error: AudioRecord not initialized"
                            }
                        testRecorder.release()
                        status
                    } catch (e: Exception) {
                        "Error: ${e.message}"
                    }
                }
            }
        } catch (e: Exception) {
            "Error: ${e.message}"
        }
    }

    override fun requestPermission() {
        // Permission request is handled at the UI level using Compose's rememberLauncherForActivityResult
    }
}
