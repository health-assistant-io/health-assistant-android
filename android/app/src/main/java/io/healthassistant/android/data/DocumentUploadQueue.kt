package io.healthassistant.android.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import io.healthassistant.shared.sync.LargeDocumentBody
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.util.UUID

/** Outcome of handing a picked document to the durable LARGE lane. */
sealed interface DocumentUploadResult {
    data class Queued(
        val id: String,
        val filename: String,
    ) : DocumentUploadResult

    data object TooLarge : DocumentUploadResult

    data class Failed(
        val message: String,
    ) : DocumentUploadResult
}

/** The ViewModel-facing seam, so the upload queue is testable without a picker. */
interface DocumentUploader {
    suspend fun enqueue(
        examId: String,
        uri: Uri,
        resolver: ContentResolver,
    ): DocumentUploadResult
}

/**
 * Copies a picked content URI into encrypted durable staging (never the cache
 * dir) and enqueues a LARGE-lane [OutboxItem]. The item id is the bridge
 * idempotency key and the bridge body is built at drain time by
 * [LargeDocumentFiles], so an offline upload survives a process restart.
 */
class DocumentUploadQueue(
    private val store: OutboxStore,
    private val stagedFiles: StagedFileStore,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val uploadCapBytes: Long = MAX_UPLOAD_BYTES,
) : DocumentUploader {
    override suspend fun enqueue(
        examId: String,
        uri: Uri,
        resolver: ContentResolver,
    ): DocumentUploadResult =
        withContext(Dispatchers.IO) {
            val declaredSize = resolver.querySize(uri)
            if (declaredSize != null && declaredSize > uploadCapBytes) return@withContext DocumentUploadResult.TooLarge
            val filename = resolver.queryFileName(uri) ?: "upload.bin"
            val contentType = resolver.getType(uri)
            val id = idGenerator()
            val bytes =
                runCatching {
                    resolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > uploadCapBytes) return@withContext DocumentUploadResult.TooLarge
                            out.write(buffer, 0, read)
                        }
                        out.toByteArray()
                    } ?: error("Couldn't read the file.")
                }.getOrElse { e ->
                    return@withContext DocumentUploadResult.Failed(e.message ?: "Couldn't read the file.")
                }
            val contentRef =
                runCatching { stagedFiles.write(id, bytes) }.getOrElse {
                    return@withContext DocumentUploadResult.Failed("Couldn't stage the file.")
                }
            val payload = metadataJson(filename, contentType)
            store.enqueue(
                OutboxItem(
                    id = id,
                    method = "POST",
                    path = "/examinations/$examId/documents",
                    payload = payload,
                    lane = OutboxLane.LARGE,
                    contentRef = contentRef,
                    createdAt = clock(),
                ),
            )
            DocumentUploadResult.Queued(id, filename)
        }

    private fun metadataJson(
        filename: String,
        contentType: String?,
    ): ByteArray {
        val meta: JsonObject =
            buildJsonObject {
                put("filename", filename)
                contentType?.let { put("content_type", it) }
                put("include_in_extraction", false)
            }
        return JSON.encodeToString(JsonObject.serializer(), meta).encodeToByteArray()
    }

    private fun ContentResolver.queryFileName(uri: Uri): String? =
        query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    private fun ContentResolver.querySize(uri: Uri): Long? =
        query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
        }

    companion object {
        const val MAX_UPLOAD_BYTES = 25L * 1024 * 1024

        private val JSON = Json { encodeDefaults = false }
    }
}

/**
 * Drain-time reader for a LARGE-lane document item: decrypts
 * [OutboxItem.contentRef] through the [StagedFileStore], builds the bridge JSON
 * body, and deletes the staged copy once the item settles.
 */
class LargeDocumentFiles(
    private val stagedFiles: StagedFileStore,
) {
    fun body(item: OutboxItem): ByteArray? {
        val ref = item.contentRef ?: return null
        val bytes = stagedFiles.read(ref) ?: return null
        return LargeDocumentBody.encode(item, bytes)
    }

    fun delete(item: OutboxItem) {
        item.contentRef?.let(stagedFiles::delete)
    }
}
