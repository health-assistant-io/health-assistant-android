package io.healthassistant.android.ui

import android.content.Context
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.R
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.DocumentOpener
import io.healthassistant.android.data.DocumentUploadResult
import io.healthassistant.android.data.DocumentUploader
import io.healthassistant.android.intake.IntakeResult
import io.healthassistant.shared.data.DocumentHubFilter
import io.healthassistant.shared.data.DocumentMutations
import io.healthassistant.shared.data.DocumentSummary
import io.healthassistant.shared.data.filterDocuments
import io.healthassistant.shared.data.repository.DocumentByteRepository
import io.healthassistant.shared.data.repository.DocumentRepository
import io.healthassistant.shared.data.repository.RefreshOutcome
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DocumentConnectionOption(
    val id: String,
    val label: String,
)

data class DocumentsUiState(
    val documents: List<DocumentSummary> = emptyList(),
    val visible: List<DocumentSummary> = emptyList(),
    val filter: DocumentHubFilter = DocumentHubFilter(),
    val loaded: Boolean = false,
    val error: Boolean = false,
    val pendingUploads: List<PendingUpload> = emptyList(),
    val mutationIssue: MutationIssue? = null,
    val connections: List<DocumentConnectionOption> = emptyList(),
    val activeConnectionId: String? = null,
)

/** Documents hub — every document of the active connection (including ones
 *  with no examination), filtered/searchable, with standalone upload. */
class DocumentsViewModel(
    private val docRepo: DocumentRepository,
    private val byteRepo: DocumentByteRepository,
    private val queue: MutationQueue,
    private val uploader: DocumentUploader,
    private val credentials: CredentialStore,
    private val drainAfterQueue: () -> Unit = {},
    private val onConnectionChanged: () -> Unit = {},
    private val nowProvider: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val filter = MutableStateFlow(DocumentHubFilter())
    private val outcome = MutableStateFlow<RefreshOutcome?>(null)
    private val pendingUploads = MutableStateFlow<List<PendingUpload>>(emptyList())
    private val mutationIssue = MutableStateFlow<MutationIssue?>(null)
    private val connections = MutableStateFlow(loadConnections())
    private val activeConnectionId = MutableStateFlow(credentials.load()?.integrationId)
    private val docMutations = DocumentMutations(queue)

    val state: StateFlow<DocumentsUiState> =
        combine(
            docRepo.observeAll(),
            filter,
            outcome,
            pendingUploads,
            mutationIssue,
            connections,
            activeConnectionId,
        ) { values ->
            @Suppress("UNCHECKED_CAST")
            val docs = values[0] as List<DocumentSummary>
            val activeFilter = values[1] as DocumentHubFilter
            val refresh = values[2] as RefreshOutcome?

            @Suppress("UNCHECKED_CAST")
            val pending = values[3] as List<PendingUpload>
            val issue = values[4] as MutationIssue?

            @Suppress("UNCHECKED_CAST")
            val connectionList = values[5] as List<DocumentConnectionOption>
            val activeId = values[6] as String?
            val visible = docs.filterDocuments(activeFilter, nowProvider())
            DocumentsUiState(
                documents = docs,
                visible = visible,
                filter = activeFilter,
                loaded = docs.isNotEmpty() || refresh == RefreshOutcome.REFRESHED,
                error = docs.isEmpty() && refresh != null && refresh != RefreshOutcome.REFRESHED,
                pendingUploads = pending,
                mutationIssue = issue,
                connections = connectionList,
                activeConnectionId = activeId,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, DocumentsUiState())

    init {
        viewModelScope.launch {
            seedPendingUploads()
            reload()
        }
    }

    fun setFilter(next: DocumentHubFilter) {
        filter.value = next
    }

    fun reload() {
        viewModelScope.launch {
            outcome.value = docRepo.refreshAll()
            settlePendingUploads()
            connections.value = loadConnections()
            activeConnectionId.value = credentials.load()?.integrationId
        }
    }

    fun upload(
        uri: android.net.Uri,
        context: Context,
        targetConnectionId: String?,
    ) {
        viewModelScope.launch {
            mutationIssue.value = null
            val before = credentials.load()?.integrationId
            when (val result = uploader.enqueueStandalone(uri, context.contentResolver, targetConnectionId)) {
                is DocumentUploadResult.Queued -> queued(result.id, result.filename, context, before)
                DocumentUploadResult.TooLarge ->
                    Toast.makeText(context, context.getString(R.string.documents_upload_too_large), Toast.LENGTH_LONG).show()
                is DocumentUploadResult.Failed ->
                    Toast.makeText(context, context.getString(R.string.documents_upload_failed, result.message), Toast.LENGTH_LONG).show()
            }
        }
    }

    /** A camera capture that was staged by [io.healthassistant.android.intake.CameraCapture]. */
    fun captured(
        result: IntakeResult?,
        context: Context,
        beforeConnectionId: String?,
    ) {
        if (result == null) return
        viewModelScope.launch {
            mutationIssue.value = null
            when (result) {
                is IntakeResult.Queued -> queued(result.id, result.filename, context, beforeConnectionId)
                IntakeResult.TooLarge ->
                    Toast.makeText(context, context.getString(R.string.documents_upload_too_large), Toast.LENGTH_LONG).show()
                IntakeResult.UnsupportedType ->
                    Toast.makeText(context, context.getString(R.string.share_intake_unsupported), Toast.LENGTH_LONG).show()
                is IntakeResult.Failed ->
                    Toast.makeText(context, context.getString(R.string.documents_upload_failed, result.message), Toast.LENGTH_LONG).show()
            }
        }
    }

    private suspend fun queued(
        id: String,
        filename: String,
        context: Context,
        beforeConnectionId: String?,
    ) {
        pendingUploads.value = pendingUploads.value + PendingUpload(id, filename)
        Toast.makeText(context, context.getString(R.string.documents_upload_queued, filename), Toast.LENGTH_SHORT).show()
        connections.value = loadConnections()
        activeConnectionId.value = credentials.load()?.integrationId
        if (activeConnectionId.value != beforeConnectionId) onConnectionChanged()
        drainAfterQueue()
        awaitDrained(id)
    }

    /** W3.5.2 — delete a document through the outbox, purging the cached row
     *  and any downloaded bytes immediately (offline-safe). */
    fun deleteDocument(docId: String) {
        viewModelScope.launch {
            mutationIssue.value = null
            val outcome =
                docMutations.delete(docId, offline = true) { id ->
                    docRepo.onDeleted(id)
                    byteRepo.onDeleted(id)
                }
            if (outcome is MutationOutcome.Queued) {
                drainAfterQueue()
                awaitDrained(outcome.mutation.id)
            }
        }
    }

    /** Re-run OCR/NLP through the outbox. */
    fun reExtractDocument(docId: String) {
        viewModelScope.launch {
            mutationIssue.value = null
            val outcome = docMutations.reExtract(docId)
            if (outcome is MutationOutcome.Queued) {
                drainAfterQueue()
                awaitDrained(outcome.mutation.id)
            }
        }
    }

    /** Link the document to an examination (PATCH through the outbox). */
    fun linkDocument(
        docId: String,
        examinationId: String,
    ) {
        viewModelScope.launch {
            mutationIssue.value = null
            val outcome = docMutations.link(docId, examinationId)
            if (outcome is MutationOutcome.Queued) {
                drainAfterQueue()
                awaitDrained(outcome.mutation.id)
            } else if (outcome is MutationOutcome.Sent) {
                reload()
            }
        }
    }

    /** Detach the document from its examination. */
    fun unlinkDocument(docId: String) {
        viewModelScope.launch {
            mutationIssue.value = null
            val outcome = docMutations.unlink(docId)
            if (outcome is MutationOutcome.Queued) {
                drainAfterQueue()
                awaitDrained(outcome.mutation.id)
            } else if (outcome is MutationOutcome.Sent) {
                reload()
            }
        }
    }

    fun cancelUpload(id: String) {
        viewModelScope.launch {
            uploader.cancel(id, activeConnectionId.value)
            pendingUploads.value = pendingUploads.value.filterNot { it.id == id }
        }
    }

    fun openDocument(
        doc: DocumentSummary,
        context: Context,
        onPreviewImage: (docId: String, filename: String?) -> Unit,
    ) {
        if (doc.isImage) {
            onPreviewImage(doc.id, doc.filename)
            return
        }
        viewModelScope.launch {
            val bytes = byteRepo.content(doc.id)
            if (bytes == null) {
                val msg =
                    if (byteRepo.canDownload()) {
                        context.getString(R.string.documents_download_failed)
                    } else {
                        context.getString(R.string.records_doc_not_downloaded)
                    }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                return@launch
            }
            launchViewer(doc, bytes, context)
        }
    }

    fun downloadDocument(
        doc: DocumentSummary,
        context: Context,
    ) {
        viewModelScope.launch {
            val bytes = byteRepo.content(doc.id)
            val msg =
                if (bytes == null) {
                    if (byteRepo.canDownload()) {
                        context.getString(R.string.documents_download_failed)
                    } else {
                        context.getString(R.string.records_doc_not_downloaded)
                    }
                } else {
                    context.getString(R.string.documents_downloaded, doc.filename ?: context.getString(R.string.records_document))
                }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchViewer(
        doc: DocumentSummary,
        bytes: ByteArray,
        context: Context,
    ) {
        val file = DocumentOpener.cacheBytes(context, doc.id, bytes, doc.filename)
        when (DocumentOpener.launch(context, file, doc.effectiveContentType)) {
            is DocumentOpener.LaunchResult.Launched -> Unit
            is DocumentOpener.LaunchResult.NoViewer ->
                Toast.makeText(context, context.getString(R.string.documents_no_viewer, doc.effectiveContentType), Toast.LENGTH_LONG).show()
        }
    }

    private suspend fun awaitDrained(id: String) {
        for (attempt in 0 until DRAIN_POLL_ATTEMPTS) {
            delay(DRAIN_POLL_INTERVAL_MS)
            val status = queue.status(id)
            if (status == null || status.status == OutboxStatus.DEAD_LETTER) break
        }
        reload()
    }

    private suspend fun seedPendingUploads() {
        val stored =
            queue
                .pending("/documents")
                .filter { it.method == "POST" }
                .filter { preview -> pendingUploads.value.none { it.id == preview.id } }
        if (stored.isEmpty()) return
        pendingUploads.value = pendingUploads.value + stored.map { PendingUpload(it.id, filename = null) }
    }

    private suspend fun settlePendingUploads() {
        if (pendingUploads.value.isEmpty()) return
        val kept = mutableListOf<PendingUpload>()
        for (row in pendingUploads.value) {
            val status = queue.status(row.id)
            when {
                status == null -> Unit
                status.status == OutboxStatus.DEAD_LETTER ->
                    mutationIssue.value = if (status.conflict) MutationIssue.CONFLICT else MutationIssue.REJECTED
                else -> kept += row
            }
        }
        pendingUploads.value = kept
    }

    private fun loadConnections(): List<DocumentConnectionOption> =
        credentials.loadAll().map { c ->
            DocumentConnectionOption(c.integrationId, c.integrationId.takeLast(8))
        }

    companion object {
        private const val DRAIN_POLL_ATTEMPTS = 10
        private const val DRAIN_POLL_INTERVAL_MS = 400L

        fun factory(
            docRepo: DocumentRepository,
            byteRepo: DocumentByteRepository,
            queue: MutationQueue,
            uploader: DocumentUploader,
            credentials: CredentialStore,
            drainAfterQueue: () -> Unit = {},
            onConnectionChanged: () -> Unit = {},
        ) = viewModelFactory {
            initializer {
                DocumentsViewModel(docRepo, byteRepo, queue, uploader, credentials, drainAfterQueue, onConnectionChanged)
            }
        }
    }
}
