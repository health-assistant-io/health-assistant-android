package io.healthassistant.android.intake

import android.content.ContentResolver
import android.provider.OpenableColumns
import io.healthassistant.android.data.DocumentUploadQueue
import io.healthassistant.android.data.DocumentUploadResult
import io.healthassistant.android.data.DocumentUploader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** The document families the intake accepts, identified from the bytes. */
enum class IntakeDocumentType(
    val mimeType: String,
    val extension: String,
) {
    PDF("application/pdf", "pdf"),
    JPEG("image/jpeg", "jpg"),
    PNG("image/png", "png"),
    GIF("image/gif", "gif"),
    WEBP("image/webp", "webp"),
    HEIC("image/heic", "heic"),
}

/** Magic-byte recognition, never the declared MIME type alone. */
object DocumentSniffer {
    fun detect(bytes: ByteArray): IntakeDocumentType? {
        if (bytes.startsWithAscii("%PDF-")) return IntakeDocumentType.PDF
        if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return IntakeDocumentType.JPEG
        }
        if (bytes.startsWith(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) {
            return IntakeDocumentType.PNG
        }
        if (bytes.startsWithAscii("GIF87a") || bytes.startsWithAscii("GIF89a")) return IntakeDocumentType.GIF
        if (bytes.size >= 12 && bytes.asciiAt(0, 4) == "RIFF" && bytes.asciiAt(8, 4) == "WEBP") {
            return IntakeDocumentType.WEBP
        }
        if (bytes.size >= 12 && bytes.asciiAt(4, 4) == "ftyp") {
            val brand = bytes.asciiAt(8, 4)
            if (brand in HEIF_BRANDS) return IntakeDocumentType.HEIC
        }
        return null
    }

    private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "heim", "heis")
}

/** Outcome of one shared file. */
sealed interface IntakeResult {
    data class Queued(
        val id: String,
        val filename: String,
    ) : IntakeResult

    data object TooLarge : IntakeResult

    data object UnsupportedType : IntakeResult

    data class Failed(
        val message: String,
    ) : IntakeResult
}

/**
 * Validates shared/captured bytes (25 MiB cap, magic-byte type) and hands them
 * to the same durable upload queue the Documents hub uses. Nothing is staged
 * until both checks pass.
 */
class DocumentIntake(
    private val uploader: DocumentUploader,
    private val maxBytes: Long = DocumentUploadQueue.MAX_UPLOAD_BYTES,
    private val openStream: (ContentResolver, android.net.Uri) -> java.io.InputStream? = { resolver, uri ->
        resolver.openInputStream(uri)
    },
) {
    suspend fun enqueue(
        files: List<SharedFile>,
        resolver: ContentResolver,
        targetConnectionId: String? = null,
    ): List<IntakeResult> = files.map { enqueueOne(it, resolver, targetConnectionId) }

    private suspend fun enqueueOne(
        file: SharedFile,
        resolver: ContentResolver,
        targetConnectionId: String?,
    ): IntakeResult =
        withContext(Dispatchers.IO) {
            val bytes =
                runCatching { readBounded(file, resolver) }
                    .getOrElse { return@withContext IntakeResult.Failed(it.message ?: "Couldn't read the file.") }
            if (bytes == null) return@withContext IntakeResult.TooLarge
            if (bytes.isEmpty()) return@withContext IntakeResult.Failed("The file is empty.")
            val type = DocumentSniffer.detect(bytes) ?: return@withContext IntakeResult.UnsupportedType
            val filename = displayName(file, resolver) ?: "shared.${type.extension}"
            when (
                val outcome =
                    uploader.enqueueBytes(
                        bytes = bytes,
                        filename = filename,
                        contentType = type.mimeType,
                        targetConnectionId = targetConnectionId,
                    )
            ) {
                is DocumentUploadResult.Queued -> IntakeResult.Queued(outcome.id, outcome.filename)
                DocumentUploadResult.TooLarge -> IntakeResult.TooLarge
                is DocumentUploadResult.Failed -> IntakeResult.Failed(outcome.message)
            }
        }

    /** The bytes, or null when the file is over [maxBytes]; never stages early. */
    private fun readBounded(
        file: SharedFile,
        resolver: ContentResolver,
    ): ByteArray? {
        val input = openStream(resolver, file.uri) ?: error("Couldn't read the file.")
        input.use { stream ->
            val output = ByteArrayOutputStream()
            val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val read = stream.read(chunk)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                output.write(chunk, 0, read)
            }
            return output.toByteArray()
        }
    }

    private fun displayName(
        file: SharedFile,
        resolver: ContentResolver,
    ): String? =
        runCatching {
            resolver
                .query(file.uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()
}

private fun ByteArray.startsWith(prefix: ByteArray): Boolean = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

private fun ByteArray.startsWithAscii(prefix: String): Boolean = startsWith(prefix.encodeToByteArray())

private fun ByteArray.asciiAt(
    offset: Int,
    length: Int,
): String = decodeToString(offset, offset + length)
