package io.healthassistant.android.data

import android.content.Context
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import io.healthassistant.shared.data.upload.UploadStaging
import java.io.File

/**
 * Durable staging for LARGE-lane upload bytes. The production implementation
 * encrypts each file at rest with a Keystore-backed AES-256-GCM master key;
 * tests supply an in-memory fake. [write] returns the opaque reference stored
 * in the outbox (never logged with PHI).
 */
interface StagedFileStore : UploadStaging {
    override fun write(
        id: String,
        bytes: ByteArray,
    ): String

    fun read(contentRef: String): ByteArray?

    override fun delete(contentRef: String)
}

/**
 * `filesDir/ha_uploads` backed by [EncryptedFile] with the same
 * `ha_db_master_key` (AES256_GCM) the encrypted databases use. Staged document
 * bytes are therefore unreadable as plaintext on disk and are decrypted only
 * in memory at drain time.
 */
class EncryptedStagedFileStore(
    context: Context,
) : StagedFileStore {
    private val appContext = context.applicationContext
    private val dir: File = File(appContext.filesDir, DIR_NAME)

    override fun write(
        id: String,
        bytes: ByteArray,
    ): String {
        dir.mkdirs()
        val file = fileFor(id)
        encryptedFile(file).openFileOutput().use { it.write(bytes) }
        return file.absolutePath
    }

    override fun read(contentRef: String): ByteArray? {
        val file = File(contentRef)
        if (!file.isFile) return null
        return runCatching { encryptedFile(file).openFileInput().use { it.readBytes() } }.getOrNull()
    }

    override fun delete(contentRef: String) {
        File(contentRef).delete()
    }

    private fun encryptedFile(file: File): EncryptedFile =
        EncryptedFile
            .Builder(
                appContext,
                file,
                MasterKey
                    .Builder(appContext, MASTER_KEY_ALIAS)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build(),
                EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB,
            ).build()

    private fun fileFor(id: String): File = File(dir, "${sanitize(id)}.bin")

    private fun sanitize(id: String): String = id.map { c -> if (c.isLetterOrDigit() || c in "-_") c else '_' }.joinToString("").take(80)

    companion object {
        const val DIR_NAME = "ha_uploads"
        const val MASTER_KEY_ALIAS = "ha_db_master_key"
    }
}
