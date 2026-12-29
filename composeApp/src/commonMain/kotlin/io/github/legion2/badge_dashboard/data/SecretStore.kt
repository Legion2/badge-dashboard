package io.github.legion2.badge_dashboard.data

/**
 * Keeps secrets such as an API key apart from the configuration, as well as the platform allows.
 * A secret is never part of a log, an error message or the configuration file.
 */
interface SecretStore {
    /** How well a secret is kept here, for telling the user. */
    val protection: String

    fun get(name: String): String?

    /** Stores [value], or forgets the secret if it is null or blank. */
    suspend fun set(
        name: String,
        value: String?,
    )
}

/** Keeps secrets in the configuration, unprotected. For platforms that offer nothing better here. */
class PlainSecretStore(
    private val config: PersistentConfig,
    override val protection: String = "Stored unencrypted with the app's settings on this device.",
) : SecretStore {
    private fun key(name: String) = "secret_$name"

    override fun get(name: String): String? = config.getConfig(key(name))?.takeIf { it.isNotBlank() }

    override suspend fun set(
        name: String,
        value: String?,
    ) {
        if (value.isNullOrBlank()) config.unsetConfig(key(name)) else config.setConfig(key(name), value.trim())
    }
}

/** Forgets everything when the app ends. For tests, and where storing failed. */
class MemorySecretStore(
    override val protection: String = "Kept until the app is closed.",
) : SecretStore {
    private val values = HashMap<String, String>()

    override fun get(name: String): String? = values[name]

    override suspend fun set(
        name: String,
        value: String?,
    ) {
        if (value.isNullOrBlank()) values.remove(name) else values[name] = value.trim()
    }
}

expect fun platformSecretStore(config: PersistentConfig): SecretStore
