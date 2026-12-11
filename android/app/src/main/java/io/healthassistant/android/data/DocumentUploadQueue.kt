package io.healthassistant.android.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import io.healthassistant.shared.data.upload.ConnectionRouter
import io.healthassistant.shared.data.upload.DocumentUploadOutcome
import io.healthassistant.shared.data.upload.DocumentUploadRepository
import io.healthassistant.shared.sync.LargeDocumentBody
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    /** Upload a letter/PDF to a patient without inventing an examination.
     *  [targetConnectionId] defaults to the active connection. */
    suspend fun enqueueStandalone(
        uri: Uri,
        resolver: ContentResolver,
        targetConnectionId: String? = null,
    ): DocumentUploadResult

    /** Stage already-read bytes (share-sheet/camera intake). */
    suspend fun enqueueBytes(
        bytes: ByteArray,
        filename: String,
        contentType: String?,
        targetConnectionId: String?,
    ): DocumentUploadResult

    /** Drop a queued upload (and its staged bytes) before it drains. A row
     *  belonging to another patient is not touched. */
    suspend fun cancel(
        id: String,
        connectionId: String? = null,
    )
}

/**
 * Copies a picked content URI into encrypted durable staging (never the cache
 * dir) and enqueues a LARGE-lane [OutboxItem]. The item id is the bridge
 * idempotency key and the bridge body is built at drain time by
 * [LargeDocumentFiles], so an offline upload survives a process restart.
 *
 * Standalone uploads use `POST /documents`; both shapes share the same local
 * 25 MiB gate and the row carries the target `connectionId`.
 */
class DocumentUploadQueue(
    private val store: OutboxStore,
    private val stagedFiles: StagedFileStore,
    private val connections: ConnectionRouter,
    idGenerator: () -> String = { UUID.randomUUID().toString() },
    clock: () -> Long = { System.currentTimeMillis() },
    private val uploadCapBytes: Long = MAX_UPLOAD_BYTES,
) : DocumentUploader {
    private val repository =
        DocumentUploadRepository(
            store = store,
            staging = stagedFiles,
            connections = connections,
            idGenerator = idGenerator,
            clock = clock,
            capBytes = uploadCapBytes,
        )

    override suspend fun enqueue(
        examId: String,
        uri: Uri,
        resolver: ContentResolver,
    ): DocumentUploadResult = enqueuePicked(uri, resolver, targetConnectionId = null, path = "/examinations/$examId/documents")

    override suspend fun enqueueStandalone(
        uri: Uri,
        resolver: ContentResolver,
        targetConnectionId: String?,
    ): DocumentUploadResult = enqueuePicked(uri, resolver, targetConnectionId, path = "/documents")

    /** Queue bytes that were already read and validated by the caller (share
     *  sheet intake). The repository still enforces the 25 MiB cap and the
     *  target patient before staging. */
    override suspend fun enqueueBytes(
        bytes: ByteArray,
        filename: String,
        contentType: String?,
        targetConnectionId: String?,
    ): DocumentUploadResult {
        if (bytes.size.toLong() > uploadCapBytes) return DocumentUploadResult.TooLarge
        return when (
            val outcome =
                repository.upload(
                    bytes = bytes,
                    filename = filename,
                    contentType = contentType,
                    targetConnectionId = targetConnectionId,
                    path = "/documents",
                    declaredSize = bytes.size.toLong(),
                )
        ) {
            is DocumentUploadOutcome.Queued -> DocumentUploadResult.Queued(outcome.id, outcome.filename)
            DocumentUploadOutcome.TooLarge -> DocumentUploadResult.TooLarge
            is DocumentUploadOutcome.Failed -> DocumentUploadResult.Failed(outcome.message)
        }
    }

    override suspend fun cancel(
        id: String,
        connectionId: String?,
    ) = repository.cancel(id, connectionId)

    private suspend fun enqueuePicked(
        uri: Uri,
        resolver: ContentResolver,
        targetConnectionId: String?,
        path: String,
    ): DocumentUploadResult =
        withContext(Dispatchers.IO) {
            val declaredSize = resolver.querySize(uri)
            val filename = resolver.queryFileName(uri) ?: "upload.bin"
            if (declaredSize != null && declaredSize > uploadCapBytes) return@withContext DocumentUploadResult.TooLarge
            val bytes =
                runCatching {
                    resolver.openInputStream(uri)?.use { input ->
                        if (declaredSize != null && declaredSize >= 0) {
                            // One buffer sized from the picker, then prove the
                            // file did not lie about its length.
                            val buffer = ByteArray(declaredSize.toInt())
                            var offset = 0
                            while (offset < buffer.size) {
                                val read = input.read(buffer, offset, buffer.size - offset)
                                if (read < 0) break
                                offset += read
                            }
                            if (input.read() != -1) return@withContext DocumentUploadResult.TooLarge
                            if (offset == buffer.size) buffer else buffer.copyOf(offset)
                        } else {
                            val out = ByteArrayOutputStream()
                            val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
                            var total = 0L
                            while (true) {
                                val read = input.read(chunk)
                                if (read <= 0) break
                                total += read
                                if (total > uploadCapBytes) return@withContext DocumentUploadResult.TooLarge
                                out.write(chunk, 0, read)
                            }
                            out.toByteArray()
                        }
                    } ?: error("Couldn't read the file.")
                }.getOrElse { e ->
                    return@withContext DocumentUploadResult.Failed(e.message ?: "Couldn't read the file.")
                }
            when (
                val outcome =
                    repository.upload(
                        bytes = bytes,
                        filename = filename,
                        contentType = resolver.getType(uri),
                        targetConnectionId = targetConnectionId,
                        path = path,
                        declaredSize = declaredSize,
                    )
            ) {
                is DocumentUploadOutcome.Queued -> DocumentUploadResult.Queued(outcome.id, outcome.filename)
                DocumentUploadOutcome.TooLarge -> DocumentUploadResult.TooLarge
                is DocumentUploadOutcome.Failed -> DocumentUploadResult.Failed(outcome.message)
            }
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

/** Android adapter: the active patient is the credential store's active id. */
class CredentialConnectionRouter(
    private val credentials: CredentialStore,
) : ConnectionRouter {
    override fun activeConnectionId(): String? = credentials.load()?.integrationId

    override fun setActive(connectionId: String) = credentials.setActive(connectionId)
}
