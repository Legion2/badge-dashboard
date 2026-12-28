package io.github.legion2.badge_dashboard

import androidx.compose.runtime.Composable
import io.github.legion2.badge_dashboard.data.AudioInput
import org.koin.compose.koinInject

@Composable
actual fun rememberPermissionLauncher(onResult: (Boolean) -> Unit): () -> Unit {
    val audioInput: AudioInput = koinInject()
    // Nothing to launch: the operating system asks by itself when capture starts
    return { onResult(audioInput.checkPermission()) }
}
