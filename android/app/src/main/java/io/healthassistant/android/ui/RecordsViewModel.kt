package io.healthassistant.android.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.BridgeUploads
import io.healthassistant.shared.data.ClinicalRecordBodies
import io.healthassistant.shared.data.ExaminationSummary
import io.healthassistant.shared.data.repository.ExaminationRepository
import io.healthassistant.shared.data.repository.RefreshOutcome
import io.healthassistant.shared.source.ManualEntrySource
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/** An examination create accepted by the outbox but not yet confirmed by the
 *  server (BUG-012) — rendered as a "pending" row until a refresh shows it. */
data class PendingExamination(
    val id: String,
    val date: String?,
    val notes: String?,
)

/**
 * Phase D — the Records tab state, owned by [RecordsViewModel]. Carries the
 * exam-list load state + the inline upload status string (separate concerns:
 * the list might be Loaded while an upload is in flight). [pending] holds
 * creates the durable outbox has accepted but the server has not confirmed.
 *
 * Kept as a sealed interface so the screen's `when (state)` branch is
 * exhaustive — adding a new state (e.g. an "auth expired" branch) forces a
 * compile error everywhere it's consumed.
 */
sealed interface RecordsUiState {
    data object Loading : RecordsUiState

    data class Loaded(
        val exams: List<ExaminationSummary>,
        val pending: List<PendingExamination> = emptyList(),
        val mutationIssue: MutationIssue? = null,
    ) : RecordsUiState

    data class Error(
        val message: String,
    ) : RecordsUiState
}

/** Result of an upload (success/failure with the filename). Kept as a
 *  standalone type so it's testable without Compose. */
sealed interface UploadResult {
    data object None : UploadResult

    data object Uploading : UploadResult

    data class Uploaded(
        val filename: String,
    ) : UploadResult

    data class Failed(
        val message: String,
    ) : UploadResult

    data object TooLarge : UploadResult
}

/**
 * Owns the Records tab's data flow + the document-upload pipeline
 * (Phase D). What moved here from the old `RecordsRoute`:
 *
 * - The exam-list load — **offline-first (M3):** the list reads from the
 *   examination cache via [ExaminationRepository.observeAll] (Room-backed,
 *   reactive, offline). [reload] only refreshes the cache from the bridge; a
 *   failure or offline leaves the saved list on screen. The `Error` state
 *   appears only when there is nothing cached AND the refresh can't succeed.
 * - The ContentResolver filename + size queries (Phase A.5 — early
 *   rejection of > 25 MiB picks before `readBytes()` OOMs a low-end device).
 * - The base64 upload via `BridgeUploads.uploadDocument`.
 * - The manual-reading submit to `ManualEntrySource` (queued for the next
 *   sync — the sync scheduler fires separately).
 *
 * The Route builds this VM via [factory] (the per-connection [BridgeClient]
 * is the non-Koin dep; [ManualEntrySource] is Koin-resolved at the call site).
 */
class RecordsViewModel(
    private val queue: MutationQueue,
    private val client: BridgeClient,
    private val manualSource: ManualEntrySource,
    private val examRepo: ExaminationRepository,
    private val loadFailedMsg: String,
    private val drainAfterQueue: () -> Unit = {},
    private val uploadCapBytes: Long = MAX_UPLOAD_BYTES,
) : ViewModel() {
    private val _upload = MutableStateFlow<UploadResult>(UploadResult.None)
    val upload: StateFlow<UploadResult> = _upload.asStateFlow()

    // The outcome of the most recent refresh attempt; null until the first one
    // settles (drives Loading → Loaded/Error for an empty cache).
    private val refreshOutcome = MutableStateFlow<RefreshOutcome?>(null)
    private val pending = MutableStateFlow<List<PendingExamination>>(emptyList())
    private val mutationIssue = MutableStateFlow<MutationIssue?>(null)

    val state: StateFlow<RecordsUiState> =
        combine(examRepo.observeAll(), refreshOutcome, pending, mutationIssue) { exams, outcome, pendingRows, issue ->
            when {
                exams.isNotEmpty() || pendingRows.isNotEmpty() ->
                    RecordsUiState.Loaded(exams, pendingRows, issue)
                outcome == null -> RecordsUiState.Loading
                outcome == RefreshOutcome.REFRESHED -> RecordsUiState.Loaded(exams)
                else -> RecordsUiState.Error(loadFailedMsg)
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, RecordsUiState.Loading)

    init {
        viewModelScope.launch {
            seedPending()
            reload()
        }
    }

    /** Refresh the exam list cache from the bridge. Called on first load + the
     *  screen's "Retry" button + after every successful upload / create (so
     *  the new doc's parent exam surfaces). No-op on the network when offline —
     *  the cache keeps rendering the saved list. */
    fun reload() {
        viewModelScope.launch {
            refreshOutcome.value = examRepo.refresh()
            settlePending()
        }
    }

    /** Phase A.5 — upload a picked document. The size pre-check happens via
     *  OpenableColumns.SIZE so a 100 MB pick never reaches readBytes() and
     *  OOMs a low-end device. The bridge's 25 MiB cap is enforced server-side
     *  too; this is the early client-side guard. */
    fun uploadDocument(
        exam: ExaminationSummary,
        uri: Uri,
        resolver: ContentResolver,
    ) {
        viewModelScope.launch {
            _upload.value = UploadResult.Uploading
            val sizeBytes = resolver.querySize(uri) ?: -1L
            if (sizeBytes > uploadCapBytes) {
                _upload.value = UploadResult.TooLarge
                return@launch
            }
            val outcome =
                runCatching {
                    val bytes =
                        resolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("Couldn't read the file.")
                    if (bytes.size.toLong() > uploadCapBytes) {
                        _upload.value = UploadResult.TooLarge
                        return@launch
                    }
                    val filename = resolver.queryFileName(uri) ?: "upload.bin"
                    val contentType = resolver.getType(uri)
                    BridgeUploads.uploadDocument(
                        client = client,
                        examId = exam.id,
                        filename = filename,
                        content = bytes,
                        clientRequestId = UUID.randomUUID().toString(),
                        contentType = contentType,
                        includeInExtraction = false,
                    )
                    UploadResult.Uploaded(filename)
                }.getOrElse { UploadResult.Failed(it.message ?: "Upload failed.") }
            _upload.value = outcome
            // A successful upload should surface the new doc on the parent
            // exam — reload the list.
            if (outcome is UploadResult.Uploaded) reload()
        }
    }

    /** Submit a manual reading (queued for the next sync via [ManualEntrySource]). */
    fun addReading(
        type: io.healthassistant.shared.healthconnect.HcType,
        value: Double,
    ) {
        viewModelScope.launch {
            manualSource.submit(
                io.healthassistant.shared.healthconnect.RawSample(
                    hcType = type,
                    value = value,
                    unit = type.defaultUnit,
                    timestamp =
                        java.time.Instant
                            .now()
                            .toString(),
                ),
            )
        }
    }

    /** Create a new examination through the durable outbox (BUG-012). The create
     *  is queued with its client UUID as the server idempotency key and shown as
     *  pending; [drainAfterQueue] wakes the sync worker, and a confirmed drain
     *  refreshes the list so the new exam appears. */
    fun createExam(
        date: String?,
        notes: String?,
    ) {
        viewModelScope.launch {
            mutationIssue.value = null
            val bodyDate = date?.trim()?.takeIf { it.isNotBlank() }
            val bodyNotes = notes?.trim()?.takeIf { it.isNotBlank() }
            val outcome =
                runCatching {
                    queue.create("/examinations") { id ->
                        ClinicalRecordBodies.examinationCreateBody(bodyDate, bodyNotes, id)
                    }
                }.getOrNull()
            if (outcome == null) {
                mutationIssue.value = MutationIssue.REJECTED
                return@launch
            }
            when (outcome) {
                is MutationOutcome.Queued -> {
                    val id = outcome.mutation.id
                    pending.value = pending.value + PendingExamination(id, bodyDate, bodyNotes)
                    drainAfterQueue()
                    awaitDrained(id)
                }
                is MutationOutcome.Sent -> reload()
                is MutationOutcome.Conflict -> mutationIssue.value = MutationIssue.CONFLICT
                is MutationOutcome.Rejected -> mutationIssue.value = MutationIssue.REJECTED
                is MutationOutcome.RetryLater -> mutationIssue.value = MutationIssue.NEEDS_CONNECTION
            }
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

    /** Restore the "pending" rows the durable outbox still holds after a process
     *  restart. Payload-free: only the id + route survive, so the date/notes are
     *  blank until a fresh create or the next refresh supplies them. */
    private suspend fun seedPending() {
        val stored =
            queue
                .pending("/examinations")
                .filter { it.method == "POST" }
                .filter { preview -> pending.value.none { it.id == preview.id } }
        if (stored.isEmpty()) return
        pending.value = pending.value + stored.map { PendingExamination(it.id, date = null, notes = null) }
    }

    /** Reconcile the pending rows with the outbox: a drained row is gone from
     *  the store and disappears on the next refresh; a dead-lettered create is
     *  surfaced instead of silently failing. */
    private suspend fun settlePending() {
        if (pending.value.isEmpty()) return
        val kept = mutableListOf<PendingExamination>()
        for (row in pending.value) {
            val status = queue.status(row.id)
            when {
                status == null -> Unit
                status.status == OutboxStatus.DEAD_LETTER ->
                    mutationIssue.value = if (status.conflict) MutationIssue.CONFLICT else MutationIssue.REJECTED
                else -> kept += row
            }
        }
        pending.value = kept
    }

    /** Surface the upload status as a single human-readable string for the
     *  Compose status line (kept in the VM so the test gate asserts it
     *  instead of needing a Compose test). Delegates to the pure
     *  [formatUploadStatus] so the mapping is unit-testable without a VM. */
    fun uploadStatusText(
        uploading: String,
        uploadedTemplate: String,
        failedTemplate: String,
        tooLarge: String,
    ): String? = formatUploadStatus(_upload.value, uploading, uploadedTemplate, failedTemplate, tooLarge)

    companion object {
        /** The bridge upload cap (provider.py MAX_UPLOAD_BYTES). Mirrored
         *  locally so the client rejects an oversized pick BEFORE reading it
         *  into memory. */
        const val MAX_UPLOAD_BYTES = 25L * 1024 * 1024

        private const val DRAIN_POLL_ATTEMPTS = 10
        private const val DRAIN_POLL_INTERVAL_MS = 400L

        fun factory(
            queue: MutationQueue,
            client: BridgeClient,
            manualSource: ManualEntrySource,
            examRepo: ExaminationRepository,
            loadFailedMsg: String,
            drainAfterQueue: () -> Unit = {},
        ) = viewModelFactory {
            initializer { RecordsViewModel(queue, client, manualSource, examRepo, loadFailedMsg, drainAfterQueue) }
        }
    }
}

/** Pure mapping from an [UploadResult] to the user-facing status line. Top-level
 *  so it's unit-testable without instantiating the VM (which would need a fake
 *  BridgeClient + ManualEntrySource — tracked as a follow-up after mockk or
 *  an interface extraction lands). */
fun formatUploadStatus(
    result: UploadResult,
    uploading: String,
    uploadedTemplate: String,
    failedTemplate: String,
    tooLarge: String,
): String? =
    when (result) {
        UploadResult.None -> null
        UploadResult.Uploading -> uploading
        is UploadResult.Uploaded -> uploadedTemplate.format(result.filename)
        is UploadResult.Failed -> failedTemplate.format(result.message)
        UploadResult.TooLarge -> tooLarge
    }

/** Best-effort filename via OpenableColumns.DISPLAY_NAME. */
private fun ContentResolver.queryFileName(uri: Uri): String? =
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }

/** Best-effort byte size via OpenableColumns.SIZE. Returns null when the
 *  provider doesn't expose it (some cloud Pickers); the caller re-checks
 *  the actual ByteArray.size after readBytes(). */
private fun ContentResolver.querySize(uri: Uri): Long? =
    query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
    }
