package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.data.PullSyncRepository
import io.healthassistant.bridge.Medication
import io.healthassistant.shared.data.ClinicalRecordBodies
import io.healthassistant.shared.data.displayName
import io.healthassistant.shared.data.repository.ClinicalRecordRepository
import io.healthassistant.shared.data.repository.RefreshOutcome
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A medication create accepted by the outbox but not yet confirmed by the
 *  server (BUG-012) — rendered as a "pending" row until a refresh shows it. */
data class PendingMedication(
    val id: String,
    val name: String,
    val dosage: String?,
)

/**
 * Phase H — immutable UI state for the Medications screen. [medications] keeps
 * its last value across refreshes (a silent reload after add/delete doesn't
 * blank the list); [pending] holds creates the durable outbox has accepted but
 * the server has not confirmed yet; [loading] is true only for the first load;
 * [error] holds a human-readable failure message.
 */
data class MedicationsUiState(
    val loading: Boolean = true,
    val medications: List<Medication> = emptyList(),
    val pending: List<PendingMedication> = emptyList(),
    val error: String? = null,
    val mutationIssue: MutationIssue? = null,
    val submitting: Boolean = false,
)

/**
 * Phase H — owns the Medications screen (list + add + delete).
 *
 * **Offline-first (M5):** the list reads from the clinical-record cache via
 * [ClinicalRecordRepository.observeMedications] (Room-backed, reactive,
 * offline). [reload] only refreshes the cache; offline or a failed refresh
 * keeps the saved list on screen (error only when the cache is empty AND the
 * refresh can't succeed).
 *
 * **Durable mutations (BUG-012):** creates go through [MutationQueue.create]
 * (client-generated UUID persisted server-side as `external_id`, so a replay
 * cannot duplicate) and appear immediately as pending rows; deletes go through
 * [MutationQueue.delete] (online-only — a transient failure surfaces "needs a
 * connection" instead of silently dropping the tap). [drainAfterQueue] wakes
 * the sync worker so an online create lands promptly.
 *
 * Observes the Phase G [PullSyncRepository.lastPullEpochMs] signal so a med
 * added on the PWA surfaces here automatically (`drop(1)` skips the initial
 * replay — first load is the explicit [reload] in `init`).
 */
class MedicationsViewModel(
    private val queue: MutationQueue,
    private val repo: ClinicalRecordRepository,
    private val drainAfterQueue: () -> Unit = {},
    pullSync: PullSyncRepository? = null,
) : ViewModel() {
    private val submitting = MutableStateFlow(false)
    private val refreshOutcome = MutableStateFlow<RefreshOutcome?>(null)
    private val pending = MutableStateFlow<List<PendingMedication>>(emptyList())
    private val mutationIssue = MutableStateFlow<MutationIssue?>(null)

    val state: StateFlow<MedicationsUiState> =
        combine(
            repo.observeMedications(),
            refreshOutcome,
            submitting,
            pending,
            mutationIssue,
        ) { meds, outcome, submittingFlag, pendingRows, issue ->
            when {
                meds.isNotEmpty() || pendingRows.isNotEmpty() ->
                    MedicationsUiState(
                        loading = false,
                        medications = meds,
                        pending = pendingRows,
                        error = null,
                        mutationIssue = issue,
                        submitting = submittingFlag,
                    )
                outcome == null ->
                    MedicationsUiState(loading = true, mutationIssue = issue, submitting = submittingFlag)
                outcome == RefreshOutcome.REFRESHED ->
                    MedicationsUiState(loading = false, mutationIssue = issue, submitting = submittingFlag)
                else ->
                    MedicationsUiState(
                        loading = false,
                        error = "load failed",
                        mutationIssue = issue,
                        submitting = submittingFlag,
                    )
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, MedicationsUiState())

    init {
        viewModelScope.launch {
            seedPending()
            reload()
        }
        if (pullSync != null) {
            viewModelScope.launch {
                pullSync.lastPullEpochMs.drop(1).collect { reload() }
            }
        }
    }

    /** Refresh the medication cache from the bridge (no-op on the network when
     *  offline — the cache keeps rendering the saved list). */
    fun reload() {
        viewModelScope.launch {
            refreshOutcome.value = repo.refreshMedications()
            settlePending()
        }
    }

    /** Add a medication. [name] is required; [dosage] optional. The create is
     *  queued durably and shown as pending; [drainAfterQueue] triggers the
     *  worker, and a confirmed drain refreshes the list. */
    fun add(
        name: String,
        dosage: String?,
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            submitting.value = true
            mutationIssue.value = null
            val bodyName = name.trim()
            val bodyDosage = dosage?.trim()?.takeIf { it.isNotBlank() }
            val outcome =
                runCatching {
                    queue.create("/medications") { id ->
                        ClinicalRecordBodies.medicationCreateBody(bodyName, bodyDosage, id)
                    }
                }.getOrNull()
            submitting.value = false
            if (outcome == null) {
                mutationIssue.value = MutationIssue.REJECTED
                return@launch
            }
            when (outcome) {
                is MutationOutcome.Queued -> {
                    val id = outcome.mutation.id
                    pending.value = pending.value + PendingMedication(id, bodyName, bodyDosage)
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

    /** Soft-delete a medication. Online-only: on success the cached row drops
     *  instantly; without a connection (or on a server conflict) the row stays
     *  and the reason is surfaced. */
    fun delete(id: String) {
        viewModelScope.launch {
            mutationIssue.value = null
            val outcome = runCatching { queue.delete("/medications/$id") }.getOrNull()
            if (outcome == null) {
                mutationIssue.value = MutationIssue.REJECTED
            } else {
                when (outcome) {
                    is MutationOutcome.Sent -> repo.onMedicationDeleted(id)
                    is MutationOutcome.Conflict -> mutationIssue.value = MutationIssue.CONFLICT
                    is MutationOutcome.Rejected -> mutationIssue.value = MutationIssue.REJECTED
                    is MutationOutcome.RetryLater -> mutationIssue.value = MutationIssue.NEEDS_CONNECTION
                    is MutationOutcome.Queued -> Unit
                }
            }
            reload()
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
     *  restart. Payload-free: only the id + route survive, so the display name is
     *  blank until [settlePending] or a fresh create supplies it. */
    private suspend fun seedPending() {
        val stored =
            queue
                .pending("/medications")
                .filter { it.method == "POST" }
                .filter { preview -> pending.value.none { it.id == preview.id } }
        if (stored.isEmpty()) return
        pending.value = pending.value + stored.map { PendingMedication(it.id, name = "", dosage = null) }
    }

    /** Reconcile the pending rows with the outbox: drop a drained row once the
     *  server snapshot shows it, and surface a dead-lettered create. */
    private suspend fun settlePending() {
        if (pending.value.isEmpty()) return
        val cachedNames = repo.observeMedications().first()
        val names = cachedNames.mapNotNull { it.displayName?.trim()?.lowercase() }.toSet()
        val kept = mutableListOf<PendingMedication>()
        for (row in pending.value) {
            val status = queue.status(row.id)
            when {
                status == null -> if (row.name.isBlank() || row.name.lowercase() in names) Unit else kept += row
                status.status == OutboxStatus.DEAD_LETTER ->
                    mutationIssue.value = if (status.conflict) MutationIssue.CONFLICT else MutationIssue.REJECTED
                else -> kept += row
            }
        }
        pending.value = kept
    }

    companion object {
        private const val DRAIN_POLL_ATTEMPTS = 10
        private const val DRAIN_POLL_INTERVAL_MS = 400L

        fun factory(
            queue: MutationQueue,
            repo: ClinicalRecordRepository,
            drainAfterQueue: () -> Unit = {},
            pullSync: PullSyncRepository? = null,
        ) = viewModelFactory {
            initializer { MedicationsViewModel(queue, repo, drainAfterQueue, pullSync) }
        }
    }
}
