package io.github.legion2.badge_dashboard.data

import dev.bluefalcon.core.ServiceFilter
import dev.bluefalcon.core.Uuid
import dev.bluefalcon.core.toUuid
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.isActive
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.pow
import kotlin.time.Duration

fun uuidFromString(uuid: String): Uuid = uuid.toUuid()

inline fun <T> retryWhen(
    condition: (cause: Throwable, attempt: Int) -> Boolean,
    block: () -> T
): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            } else if (condition(e, attempt)) {
                attempt++
                continue
            } else {
                throw e
            }
        }
    }
}

fun intervalFlow(duration: Duration) = flow {
    while (currentCoroutineContext().isActive) {
        emit(Unit)
        delay(duration)
    }
}.buffer(Channel.RENDEZVOUS)

inline fun <T> Flow<T>.backoff(
    maxBackoff: Duration,
    backoffStep: Duration,
    crossinline action: suspend FlowCollector<T>.(cause: Throwable, backoff: Duration) -> Unit,
) = retryWhen { cause, attempt ->
    val backoff = minOf(backoffStep * 2.0.pow(attempt.toDouble()), maxBackoff)
    action(cause, backoff)
    delay(backoff)
    true
}

fun Flow<ShortArray>.asFlowOfChunks(
    audioBufferSize: Int
): Flow<ShortArray> {
    return flow {
        var pendingAudioData = ShortArray(0)
        collect { newAudioData ->
            pendingAudioData += newAudioData
            while (pendingAudioData.size >= audioBufferSize) {
                // create new chunk
                val newChunk = pendingAudioData.take(audioBufferSize).toShortArray()
                emit(newChunk)

                // store leftover without right context for later
                pendingAudioData =
                    pendingAudioData.drop(audioBufferSize).toShortArray()
            }
        }

        // emit remaining audio data and set end of stream
        emit(pendingAudioData)
    }
}

internal fun getServiceFilter(): ServiceFilter = ServiceFilter(SERVICE_UUID)