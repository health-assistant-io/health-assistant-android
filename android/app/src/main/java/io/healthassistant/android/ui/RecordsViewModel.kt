package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.ClinicalRecordBodies
import io.healthassistant.shared.data.ExamEdit
import io.healthassistant.shared.data.ExamEditState
import io.healthassistant.shared.data.ExaminationSummary
import io.healthassistant.shared.data.RecordEdits
import io.healthassistant.shared.data.repository.ExaminationRepository
import io.healthassistant.shared.data.repository.RefreshOutcome
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.HealthConnectMapper
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.SyncItems
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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
        /** False once the bridge reports `feature_disabled` for `PUT /examinations/{id}`. */
        val examEditDisabled: Boolean = false,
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
 * - The manual-reading submit through the durable outbox (`/sync`, BUG-012):
 *   queued with the same [MutationQueue] as every other mutation, drained by the
 *   existing `/sync` grouping.
 *
 * The Route builds this VM via [factory] (the per-connection [BridgeClient]
 * is the non-Koin dep; the queue is built from [MutationQueueProvider] at the
 * call site).
 */
class RecordsViewModel(
    private val queue: MutationQueue,
    private val client: BridgeClient,
    private val examRepo: ExaminationRepository,
    private val loadFailedMsg: String,
    private val drainAfterQueue: () -> Unit = {},
    /** Probe `PUT /examinations/{id}` on load so a flag-off server never shows
     *  an edit affordance that would fail. Off in unit tests that do not care. */
    private val probeEdit: Boolean = false,
) : ViewModel() {
    private val _upload = MutableStateFlow<UploadResult>(UploadResult.None)
    val upload: StateFlow<UploadResult> = _upload.asStateFlow()

    // The outcome of the most recent refresh attempt; null until the first one
    // settles (drives Loading → Loaded/Error for an empty cache).
    private val refreshOutcome = MutableStateFlow<RefreshOutcome?>(null)
    private val pending = MutableStateFlow<List<PendingExamination>>(emptyList())
    private val mutationIssue = MutableStateFlow<MutationIssue?>(null)
    private val editDisabled = MutableStateFlow(probeEdit)
    private val edits = RecordEdits(queue)

    val state: StateFlow<RecordsUiState> =
        combine(
            examRepo.observeAll(),
            refreshOutcome,
            pending,
            mutationIssue,
            editDisabled,
        ) { exams, outcome, pendingRows, issue, disabled ->
            when {
                exams.isNotEmpty() || pendingRows.isNotEmpty() ->
                    RecordsUiState.Loaded(exams, pendingRows, issue, disabled)
                outcome == null -> RecordsUiState.Loading
                outcome == RefreshOutcome.REFRESHED -> RecordsUiState.Loaded(exams, examEditDisabled = disabled)
                else -> RecordsUiState.Error(loadFailedMsg)
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, RecordsUiState.Loading)

    init {
        viewModelScope.launch {
            if (probeEdit) {
                editDisabled.value = edits.probeExamEdit() != ExamEditState.AVAILABLE
            }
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

    /** Submit a manual reading through the durable outbox (BUG-012). The reading
     *  is mapped to a `SyncPayload` and queued on `/sync`, so it survives a
     *  process restart and drains with the existing `/sync` grouping. The item
     *  id is not part of `SyncPayload`, so a retry after an unacknowledged send
     *  can duplicate the observation server-side; BUG-014 (server observation
     *  identity) closes that residual risk. */
    fun addReading(
        type: HcType,
        value: Double,
    ) {
        viewModelScope.launch {
            val sample =
                RawSample(
                    hcType = type,
                    value = value,
                    unit = type.defaultUnit,
                    timestamp =
                        java.time.Instant
                            .now()
                            .toString(),
                )
            val outcome =
                runCatching {
                    queue.create("/sync") {
                        SyncItems.recordBody(
                            clientVersion = MANUAL_CLIENT_VERSION,
                            sourceSystem = MANUAL_SOURCE_SYSTEM,
                            record = HealthConnectMapper.map(sample),
                        )
                    }
                }.getOrNull()
            when (outcome) {
                is MutationOutcome.Queued -> drainAfterQueue()
                is MutationOutcome.Conflict -> mutationIssue.value = MutationIssue.CONFLICT
                is MutationOutcome.Sent -> Unit
                is MutationOutcome.Rejected,
                is MutationOutcome.RetryLater,
                null,
                -> mutationIssue.value = MutationIssue.REJECTED
            }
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

    /**
     * W3.5.1 — edit an examination's notes/date through the outbox. The bridge
     * route is flag-gated; a 404 `feature_disabled` hides the affordance and
     * shows why instead of retrying a disabled write.
     */
    fun editExam(
        examId: String,
        date: String?,
        notes: String?,
    ) {
        viewModelScope.launch {
            mutationIssue.value = null
            val outcome =
                runCatching {
                    edits.editExamination(
                        id = examId,
                        notes = notes?.trim()?.takeIf { it.isNotBlank() },
                        date = date?.trim()?.takeIf { it.isNotBlank() },
                    )
                }.getOrNull()
            when (outcome) {
                null -> mutationIssue.value = MutationIssue.REJECTED
                is MutationOutcome.Queued -> {
                    drainAfterQueue()
                    awaitDrained(outcome.mutation.id)
                }
                is MutationOutcome.Sent -> reload()
                is MutationOutcome.Conflict -> mutationIssue.value = MutationIssue.CONFLICT
                is MutationOutcome.Rejected ->
                    if (ExamEdit.stateOf(outcome) == ExamEditState.DISABLED) {
                        editDisabled.value = true
                        mutationIssue.value = MutationIssue.FEATURE_DISABLED
                    } else {
                        mutationIssue.value = MutationIssue.REJECTED
                    }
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
        private const val DRAIN_POLL_ATTEMPTS = 10
        private const val DRAIN_POLL_INTERVAL_MS = 400L
        private const val MANUAL_CLIENT_VERSION = "0.1"
        private const val MANUAL_SOURCE_SYSTEM = "manual"

        fun factory(
            queue: MutationQueue,
            client: BridgeClient,
            examRepo: ExaminationRepository,
            loadFailedMsg: String,
            drainAfterQueue: () -> Unit = {},
        ) = viewModelFactory {
            initializer { RecordsViewModel(queue, client, examRepo, loadFailedMsg, drainAfterQueue, probeEdit = true) }
        }
    }
}

/** Pure mapping from an [UploadResult] to the user-facing status line. Top-level
 *  so it's unit-testable without instantiating the VM (which would need a fake
 *  BridgeClient + MutationQueue — tracked as a follow-up after mockk or an
 *  interface extraction lands). */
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
