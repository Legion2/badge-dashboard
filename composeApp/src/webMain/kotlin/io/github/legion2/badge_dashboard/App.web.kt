package io.github.legion2.badge_dashboard

import androidx.compose.runtime.Composable

@Composable
actual fun rememberPermissionLauncher(onResult: (Boolean) -> Unit): () -> Unit {
    // No-op: Audio input not implemented for Web
    return { onResult(false) }
}
