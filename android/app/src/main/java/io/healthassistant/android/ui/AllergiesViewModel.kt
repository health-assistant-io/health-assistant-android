package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.data.PullSyncRepository
import io.healthassistant.bridge.Allergy
import io.healthassistant.shared.data.ClinicalRecordBodies
import io.healthassistant.shared.data.RecordEdits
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

/** An allergy create accepted by the outbox but not yet confirmed by the
 *  server (BUG-012). */
data class PendingAllergy(
    val id: String,
    val name: String,
    val criticality: String?,
)

/**
 * Phase H — immutable UI state for the Allergies screen. Mirrors
 * [MedicationsUiState]: the list survives silent refreshes, [pending] holds
 * outbox-accepted creates, [loading] is true only for the first load, [error]
 * holds a failure message.
 */
data class AllergiesUiState(
    val loading: Boolean = true,
    val allergies: List<Allergy> = emptyList(),
    val pending: List<PendingAllergy> = emptyList(),
    val error: String? = null,
    val mutationIssue: MutationIssue? = null,
    val submitting: Boolean = false,
)

/**
 * Phase H — owns the Allergies screen (list + add + delete).
 *
 * **Offline-first (M5):** the list reads from the clinical-record cache via
 * [ClinicalRecordRepository.observeAllergies] (Room-backed, reactive,
 * offline). [reload] only refreshes the cache; offline or a failed refresh
 * keeps the saved list on screen.
 *
 * **Durable mutations (BUG-012):** creates go through [MutationQueue.create]
 * (client UUID = server-side idempotency key) and appear immediately as
 * pending rows; deletes go through [MutationQueue.delete] (online-only, with a
 * visible "needs a connection" message instead of a silent drop).
 *
 * Observes the Phase G [PullSyncRepository.lastPullEpochMs] signal so an allergy
 * added on the PWA surfaces here automatically.
 */
class AllergiesViewModel(
    private val queue: MutationQueue,
    private val repo: ClinicalRecordRepository,
    private val drainAfterQueue: () -> Unit = {},
    pullSync: PullSyncRepository? = null,
) : ViewModel() {
    private val submitting = MutableStateFlow(false)
    private val refreshOutcome = MutableStateFlow<RefreshOutcome?>(null)
    private val pending = MutableStateFlow<List<PendingAllergy>>(emptyList())
    private val mutationIssue = MutableStateFlow<MutationIssue?>(null)
    private val edits = RecordEdits(queue)

    val state: StateFlow<AllergiesUiState> =
        combine(
            repo.observeAllergies(),
            refreshOutcome,
            submitting,
            pending,
            mutationIssue,
        ) { allergies, outcome, submittingFlag, pendingRows, issue ->
            when {
                allergies.isNotEmpty() || pendingRows.isNotEmpty() ->
                    AllergiesUiState(
                        loading = false,
                        allergies = allergies,
                        pending = pendingRows,
                        error = null,
                        mutationIssue = issue,
                        submitting = submittingFlag,
                    )
                outcome == null ->
                    AllergiesUiState(loading = true, mutationIssue = issue, submitting = submittingFlag)
                outcome == RefreshOutcome.REFRESHED ->
                    AllergiesUiState(loading = false, mutationIssue = issue, submitting = submittingFlag)
                else ->
                    AllergiesUiState(
                        loading = false,
                        error = "load failed",
                        mutationIssue = issue,
                        submitting = submittingFlag,
                    )
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, AllergiesUiState())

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

    /** Refresh the allergy cache from the bridge (no-op on the network when
     *  offline). */
    fun reload() {
        viewModelScope.launch {
            refreshOutcome.value = repo.refreshAllergies()
            settlePending()
        }
    }

    /** Add an allergy. [name] is required; [criticality] optional. The create
     *  is queued durably and shown as pending. */
    fun add(
        name: String,
        criticality: String?,
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            submitting.value = true
            mutationIssue.value = null
            val bodyName = name.trim()
            val bodyCriticality = criticality?.trim()?.takeIf { it.isNotBlank() }
            val outcome =
                runCatching {
                    queue.create("/allergies") { id ->
                        ClinicalRecordBodies.allergyCreateBody(bodyName, bodyCriticality, id)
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
                    pending.value = pending.value + PendingAllergy(id, bodyName, bodyCriticality)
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

    /** Edit an allergy through the outbox (name / criticality / clinical status). */
    fun edit(
        id: String,
        name: String?,
        criticality: String?,
        clinicalStatus: String?,
    ) {
        viewModelScope.launch {
            submitting.value = true
            mutationIssue.value = null
            val outcome =
                runCatching {
                    edits.editAllergy(
                        id = id,
                        name = name?.trim()?.takeIf { it.isNotBlank() },
                        criticality = criticality?.trim()?.takeIf { it.isNotBlank() },
                        clinicalStatus = clinicalStatus?.trim()?.takeIf { it.isNotBlank() },
                    )
                }.getOrNull()
            submitting.value = false
            when (outcome) {
                null -> mutationIssue.value = MutationIssue.REJECTED
                is MutationOutcome.Queued -> {
                    drainAfterQueue()
                    awaitDrained(outcome.mutation.id)
                }
                is MutationOutcome.Sent -> reload()
                is MutationOutcome.Conflict -> mutationIssue.value = MutationIssue.CONFLICT
                is MutationOutcome.Rejected -> mutationIssue.value = MutationIssue.REJECTED
                is MutationOutcome.RetryLater -> mutationIssue.value = MutationIssue.NEEDS_CONNECTION
            }
        }
    }

    /** Delete an allergy through the outbox. The cached row is purged as soon as
     *  the delete is queued (offline-safe), so a transient failure never leaves
     *  a row the user removed. */
    fun delete(id: String) {
        viewModelScope.launch {
            mutationIssue.value = null
            when (val outcome = edits.deleteAllergy(id, offline = true)) {
                is MutationOutcome.Queued -> {
                    repo.onAllergyDeleted(id)
                    drainAfterQueue()
                    awaitDrained(outcome.mutation.id)
                }
                is MutationOutcome.Sent -> {
                    repo.onAllergyDeleted(id)
                    reload()
                }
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
     *  restart. Payload-free: only the id + route survive, so the display name is
     *  blank until [settlePending] or a fresh create supplies it. */
    private suspend fun seedPending() {
        val stored =
            queue
                .pending("/allergies")
                .filter { it.method == "POST" }
                .filter { preview -> pending.value.none { it.id == preview.id } }
        if (stored.isEmpty()) return
        pending.value = pending.value + stored.map { PendingAllergy(it.id, name = "", criticality = null) }
    }

    /** Reconcile pending rows with the outbox: drop a drained row once the
     *  server snapshot shows it, and surface a dead-lettered create. */
    private suspend fun settlePending() {
        if (pending.value.isEmpty()) return
        val cachedNames = repo.observeAllergies().first()
        val names = cachedNames.mapNotNull { it.displayName?.trim()?.lowercase() }.toSet()
        val kept = mutableListOf<PendingAllergy>()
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
            initializer { AllergiesViewModel(queue, repo, drainAfterQueue, pullSync) }
        }
    }
}
