package io.github.legion2.badge_dashboard.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KEY_ALIAS = "badge_dashboard_secrets"
private const val TRANSFORMATION = "AES/GCM/NoPadding"

/**
 * Keeps secrets encrypted with a key that stays in the Android Keystore, so that the stored value
 * is of no use in a backup or on another device.
 */
class KeystoreSecretStore :
    SecretStore,
    KoinComponent {
    private val context: Context by inject()
    private val preferences by lazy { context.getSharedPreferences("secrets", Context.MODE_PRIVATE) }

    override val protection = "Stored encrypted with a key from the Android Keystore of this device."

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec
                    .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    override fun get(name: String): String? {
        val stored = preferences.getString(name, null) ?: return null
        return try {
            val (iv, text) = stored.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
            Cipher
                .getInstance(TRANSFORMATION)
                .apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
                .doFinal(text)
                .decodeToString()
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    override suspend fun set(
        name: String,
        value: String?,
    ) {
        if (value.isNullOrBlank()) {
            preferences.edit().remove(name).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val text = cipher.doFinal(value.trim().encodeToByteArray())
        val stored = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(text, Base64.NO_WRAP)
        preferences.edit().putString(name, stored).apply()
    }
}

actual fun platformSecretStore(config: PersistentConfig): SecretStore = KeystoreSecretStore()
