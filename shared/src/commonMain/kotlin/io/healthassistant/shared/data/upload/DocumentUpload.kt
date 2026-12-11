package io.healthassistant.shared.data.upload

import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Bridge document upload cap; the server returns 413 past it. */
const val MAX_DOCUMENT_UPLOAD_BYTES: Long = 25L * 1024 * 1024

const val STANDALONE_DOCUMENTS_PATH: String = "/documents"

/** The active-patient seam (the Android adapter wraps the encrypted credential store). */
interface ConnectionRouter {
    fun activeConnectionId(): String?

    fun setActive(connectionId: String)
}

/** Durable staging for LARGE-lane bytes (Android: encrypted files under `ha_uploads`). */
interface UploadStaging {
    /** Persist [bytes] under [id]; null means staging failed. */
    fun write(
        id: String,
        bytes: ByteArray,
    ): String?

    fun delete(contentRef: String)
}

sealed interface DocumentUploadOutcome {
    data class Queued(
        val id: String,
        val filename: String,
    ) : DocumentUploadOutcome

    data object TooLarge : DocumentUploadOutcome

    data class Failed(
        val message: String,
    ) : DocumentUploadOutcome
}

/**
 * Queues a document on the durable LARGE lane. A standalone upload uses
 * [STANDALONE_DOCUMENTS_PATH] and invents no examination; an exam upload passes
 * `"/examinations/{id}/documents"`.
 *
 * The cap is enforced here, before staging and before the outbox write, so a
 * file over 25 MiB never reaches the queue. A target connection other than the
 * active one is activated BEFORE the enqueue, so the row is never attributable
 * to the previous patient.
 */
class DocumentUploadRepository(
    private val store: OutboxStore,
    private val staging: UploadStaging,
    private val connections: ConnectionRouter,
    private val idGenerator: () -> String,
    private val clock: () -> Long,
    private val capBytes: Long = MAX_DOCUMENT_UPLOAD_BYTES,
) {
    suspend fun upload(
        bytes: ByteArray,
        filename: String,
        contentType: String?,
        targetConnectionId: String? = null,
        path: String = STANDALONE_DOCUMENTS_PATH,
        includeInExtraction: Boolean = false,
        declaredSize: Long? = null,
    ): DocumentUploadOutcome {
        if ((declaredSize != null && declaredSize > capBytes) || bytes.size.toLong() > capBytes) {
            return DocumentUploadOutcome.TooLarge
        }
        val target = targetConnectionId ?: connections.activeConnectionId()
        if (target.isNullOrBlank()) return DocumentUploadOutcome.Failed("No active connection.")
        if (target != connections.activeConnectionId()) connections.setActive(target)

        val id = idGenerator()
        val contentRef = runCatching { staging.write(id, bytes) }.getOrNull()
        if (contentRef == null) return DocumentUploadOutcome.Failed("Couldn't stage the file.")
        val payload =
            metadataJson(
                filename = filename.ifBlank { "upload.bin" },
                contentType = contentType,
                includeInExtraction = includeInExtraction,
            )
        store.enqueue(
            OutboxItem(
                id = id,
                method = "POST",
                path = path,
                payload = payload,
                lane = OutboxLane.LARGE,
                contentRef = contentRef,
                createdAt = clock(),
                connectionId = target,
            ),
        )
        return DocumentUploadOutcome.Queued(id, filename.ifBlank { "upload.bin" })
    }

    /** Cancel a queued upload and delete its staged bytes. When
     *  [connectionId] is set, a row belonging to another patient is left
     *  untouched. */
    suspend fun cancel(
        id: String,
        connectionId: String? = null,
    ) {
        val item = store.get(id) ?: return
        if (connectionId != null && item.connectionId != connectionId) return
        item.contentRef?.let(staging::delete)
        store.cancel(id)
    }

    private fun metadataJson(
        filename: String,
        contentType: String?,
        includeInExtraction: Boolean,
    ): ByteArray {
        val meta: JsonObject =
            buildJsonObject {
                put("filename", filename)
                contentType?.let { put("content_type", it) }
                put("include_in_extraction", includeInExtraction)
            }
        return JSON.encodeToString(JsonObject.serializer(), meta).encodeToByteArray()
    }

    private companion object {
        val JSON = Json { encodeDefaults = false }
    }
}
