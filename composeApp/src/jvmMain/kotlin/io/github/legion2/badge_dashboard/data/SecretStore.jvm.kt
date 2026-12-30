package io.github.legion2.badge_dashboard.data

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * Keeps each secret in a file of its own in [directory] that only the user may read.
 * The content is not encrypted: the desktop has no key store that works without further setup.
 */
class FileSecretStore(
    private val directory: File,
) : SecretStore {
    override val protection = "Stored unencrypted in ${directory.path}, readable only by your user account."

    private fun file(name: String) = File(directory, "$name.secret")

    override fun get(name: String): String? =
        try {
            file(name).takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: IOException) {
            null
        }

    override suspend fun set(
        name: String,
        value: String?,
    ) {
        val file = file(name)
        if (value.isNullOrBlank()) {
            file.delete()
            return
        }
        directory.mkdirs()
        file.delete()
        try {
            Files.createFile(file.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } catch (_: UnsupportedOperationException) {
            // Windows has no such permissions; the file is in the user's profile
            file.createNewFile()
            file.setReadable(false, false)
            file.setReadable(true, true)
        }
        file.writeText(value.trim())
    }
}

actual fun platformSecretStore(config: PersistentConfig): SecretStore =
    FileSecretStore(File(System.getProperty("user.home"), ".badge-dashboard"))
