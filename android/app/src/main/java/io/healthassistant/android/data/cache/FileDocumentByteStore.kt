package io.healthassistant.android.data.cache

import android.content.Context
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import io.healthassistant.android.data.EncryptedStagedFileStore
import io.healthassistant.shared.data.cache.DocumentByteStore
import java.io.File

/** The file-level encryption seam; the production codec is [EncryptedDocumentFileCodec]. */
interface DocumentFileCodec {
    fun write(
        file: File,
        bytes: ByteArray,
    )

    fun read(file: File): ByteArray
}

/** AES-256-GCM via [EncryptedFile] and the app's `ha_db_master_key`. */
class EncryptedDocumentFileCodec(
    context: Context,
) : DocumentFileCodec {
    private val appContext = context.applicationContext

    override fun write(
        file: File,
        bytes: ByteArray,
    ) {
        encryptedFile(file).openFileOutput().use { it.write(bytes) }
    }

    override fun read(file: File): ByteArray = encryptedFile(file).openFileInput().use { it.readBytes() }

    private fun encryptedFile(file: File): EncryptedFile =
        EncryptedFile
            .Builder(
                appContext,
                file,
                MasterKey
                    .Builder(appContext, EncryptedStagedFileStore.MASTER_KEY_ALIAS)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build(),
                EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB,
            ).build()
}

/**
 * File-based [DocumentByteStore] (offline-first M4). Stores one
 * AES-256-GCM-encrypted file per document under `filesDir/ha_docs/` — private
 * storage, survives cache-dir cleanup, excluded from system backups by the app's
 * backup rules. Writes are atomic (tmp + rename) so a killed process never
 * leaves a torn file; LRU order is the file's last-modified time, refreshed on
 * every write.
 *
 * A plaintext file left by an older install is migrated on first read (read,
 * re-encrypt, atomically replace). If migration fails the plaintext copy is
 * deleted and the read returns null, so unencrypted PHI never stays at rest.
 *
 * The filename is the document id (a server UUID) with an `.bin` suffix —
 * never user input, so no traversal risk; [open] consumers read via
 * FileProvider which needs a recognizable name, so the caller copies/renames
 * when handing off to a viewer.
 */
class FileDocumentByteStore(
    context: Context,
    private val codec: DocumentFileCodec = EncryptedDocumentFileCodec(context),
) : DocumentByteStore {
    private val dir: File = File(context.applicationContext.filesDir, DIR_NAME)

    override fun read(docId: String): ByteArray? {
        val file = fileFor(docId)
        if (!file.isFile) return null
        runCatching { codec.read(file) }.getOrNull()?.let { return it }
        val legacy = runCatching { file.readBytes() }.getOrNull() ?: return null
        return runCatching {
            write(docId, legacy)
            require(fileFor(docId).isFile && codec.read(fileFor(docId)).contentEquals(legacy))
            legacy
        }.getOrElse {
            file.delete()
            null
        }
    }

    override fun write(
        docId: String,
        bytes: ByteArray,
    ) {
        dir.mkdirs()
        val destination = fileFor(docId)
        val tmp = File(dir, "${destination.name}$TMP_SUFFIX")
        runCatching {
            codec.write(tmp, bytes)
            if (!tmp.renameTo(destination)) {
                destination.delete()
                tmp.renameTo(destination)
            }
            destination.setLastModified(System.currentTimeMillis())
        }.onFailure {
            tmp.delete()
        }
    }

    override fun delete(docId: String) {
        fileFor(docId).delete()
    }

    override fun totalBytes(): Long = listFiles().sumOf { it.length() }

    override fun evictLRU(capBytes: Long): List<String> {
        val evicted = mutableListOf<String>()
        var total = totalBytes()
        val byAge = listFiles().sortedBy { it.lastModified() }
        for (file in byAge) {
            if (total <= capBytes) break
            total -= file.length()
            if (file.delete()) evicted += docIdOf(file)
        }
        return evicted
    }

    override fun clear() {
        listFiles().forEach { it.delete() }
    }

    /** The backing file for [docId] — for FileProvider-based viewer launch. */
    fun fileFor(docId: String): File = File(dir, "${sanitize(docId)}.bin")

    private fun listFiles(): List<File> = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(TMP_SUFFIX) } ?: emptyList()

    private fun docIdOf(file: File): String = file.name.removeSuffix(".bin")

    private fun sanitize(id: String): String = id.map { c -> if (c.isLetterOrDigit() || c in "-_") c else '_' }.joinToString("").take(80)

    private companion object {
        const val DIR_NAME = "ha_docs"
        const val TMP_SUFFIX = ".tmp"
    }
}
