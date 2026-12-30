package io.github.legion2.badge_dashboard.data

actual fun platformSecretStore(config: PersistentConfig): SecretStore = PlainSecretStore(config)
