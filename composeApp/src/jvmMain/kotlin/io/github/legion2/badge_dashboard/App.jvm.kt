package io.github.legion2.badge_dashboard

import androidx.compose.runtime.Composable

@Composable
actual fun rememberPermissionLauncher(onResult: (Boolean) -> Unit): () -> Unit {
    // No-op: Audio input not supported on Desktop
    return { onResult(false) }
}
