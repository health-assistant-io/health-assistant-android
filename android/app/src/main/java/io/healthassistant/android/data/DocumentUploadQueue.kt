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
import java.io.File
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
 * Copies a picked content URI into durable app storage (`filesDir/ha_uploads`,
 * never the cache dir) and enqueues a LARGE-lane [OutboxItem]. The item id is
 * the bridge idempotency key and the bridge body is built at drain time by
 * [LargeDocumentFiles], so an offline upload survives a process restart.
 */
class DocumentUploadQueue(
    context: android.content.Context,
    private val store: OutboxStore,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val uploadCapBytes: Long = MAX_UPLOAD_BYTES,
) : DocumentUploader {
    private val appContext = context.applicationContext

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
            val dir = File(appContext.filesDir, DIR_NAME).apply { mkdirs() }
            val file = File(dir, "$id.bin")
            val copy =
                runCatching {
                    resolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var total = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                total += read
                                if (total > uploadCapBytes) {
                                    file.delete()
                                    return@withContext DocumentUploadResult.TooLarge
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                    } ?: error("Couldn't read the file.")
                }
            copy.exceptionOrNull()?.let { e ->
                file.delete()
                return@withContext DocumentUploadResult.Failed(e.message ?: "Couldn't read the file.")
            }
            if (!file.exists()) return@withContext DocumentUploadResult.Failed("Couldn't read the file.")
            val payload = metadataJson(filename, contentType)
            store.enqueue(
                OutboxItem(
                    id = id,
                    method = "POST",
                    path = "/examinations/$examId/documents",
                    payload = payload,
                    lane = OutboxLane.LARGE,
                    contentRef = file.absolutePath,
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
        const val DIR_NAME = "ha_uploads"

        private val JSON = Json { encodeDefaults = false }
    }
}

/**
 * Drain-time reader for a LARGE-lane document item: reads [OutboxItem.contentRef]
 * into the bridge JSON body and deletes the durable copy once the item settles.
 */
object LargeDocumentFiles {
    fun body(item: OutboxItem): ByteArray? {
        val ref = item.contentRef ?: return null
        val file = File(ref)
        if (!file.isFile) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return LargeDocumentBody.encode(item, bytes)
    }

    fun delete(item: OutboxItem) {
        val ref = item.contentRef ?: return
        runCatching { File(ref).delete() }
    }
}
