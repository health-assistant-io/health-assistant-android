package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.data.PullSyncRepository
import io.healthassistant.bridge.ClinicalEvent
import io.healthassistant.bridge.Vaccine
import io.healthassistant.shared.data.RecordEdits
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A vaccine create accepted by the outbox but not yet confirmed. */
data class PendingVaccine(
    val id: String,
    val name: String,
)

/** Phase H + W3.5.1 — UI state for the Vaccines screen. */
data class VaccinesUiState(
    val loading: Boolean = true,
    val vaccines: List<Vaccine> = emptyList(),
    val pending: List<PendingVaccine> = emptyList(),
    val error: String? = null,
    val mutationIssue: MutationIssue? = null,
)

/** A clinical-event create accepted by the outbox but not yet confirmed. */
data class PendingEvent(
    val id: String,
    val title: String,
)

/** Phase H + W3.5.1 — UI state for the Clinical Events screen. */
data class ClinicalEventsUiState(
    val loading: Boolean = true,
    val events: List<ClinicalEvent> = emptyList(),
    val pending: List<PendingEvent> = emptyList(),
    val error: String? = null,
    val mutationIssue: MutationIssue? = null,
)

/**
 * Phase H — owns the Vaccines screen (list-only for v2; the bridge CRUD paths
 * for vaccines exist, add/edit is a follow-up).
 *
 * **Offline-first (M5):** the list reads from the clinical-record cache via
 * [ClinicalRecordRepository.observeVaccines] (Room-backed, reactive, offline);
 * [reload] only refreshes the cache. Also reloads on the Phase G pull signal
 * so a vaccination logged on the PWA shows up here automatically.
 */
class VaccinesViewModel(
    private val queue: MutationQueue,
    private val repo: ClinicalRecordRepository,
    private val drainAfterQueue: () -> Unit = {},
    pullSync: PullSyncRepository? = null,
) : ViewModel() {
    private val refreshOutcome = MutableStateFlow<RefreshOutcome?>(null)
    private val pending = MutableStateFlow<List<PendingVaccine>>(emptyList())
    private val mutationIssue = MutableStateFlow<MutationIssue?>(null)
    private val edits = RecordEdits(queue)

    val state: StateFlow<VaccinesUiState> =
        combine(repo.observeVaccines(), refreshOutcome, pending, mutationIssue) { vaccines, outcome, pendingRows, issue ->
            when {
                vaccines.isNotEmpty() || pendingRows.isNotEmpty() ->
                    VaccinesUiState(loading = false, vaccines = vaccines, pending = pendingRows, mutationIssue = issue)
                outcome == null -> VaccinesUiState(loading = true, mutationIssue = issue)
                outcome == RefreshOutcome.REFRESHED -> VaccinesUiState(loading = false, mutationIssue = issue)
                else -> VaccinesUiState(loading = false, error = "load failed", mutationIssue = issue)
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, VaccinesUiState())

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

    /** Refresh the vaccine cache from the bridge (no-op on the network when
     *  offline). */
    fun reload() {
        viewModelScope.launch {
            refreshOutcome.value = repo.refreshVaccines()
            settlePending()
        }
    }

    fun create(
        name: String,
        administeredAt: String?,
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            mutationIssue.value = null
            val outcome = runCatching { edits.createVaccine(name.trim(), administeredAt) }.getOrNull()
            when (outcome) {
                null -> mutationIssue.value = MutationIssue.REJECTED
                is MutationOutcome.Queued -> {
                    pending.value = pending.value + PendingVaccine(outcome.mutation.id, name.trim())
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

    fun edit(
        id: String,
        name: String?,
        status: String?,
        administeredAt: String?,
        note: String?,
    ) {
        viewModelScope.launch {
            mutationIssue.value = null
            val outcome =
                runCatching { edits.editVaccine(id, name?.trim()?.takeIf { it.isNotBlank() }, status, administeredAt, note) }.getOrNull()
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

    fun delete(id: String) {
        viewModelScope.launch {
            mutationIssue.value = null
            when (val outcome = edits.deleteVaccine(id, offline = true)) {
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

    private suspend fun awaitDrained(id: String) {
        for (attempt in 0 until DRAIN_POLL_ATTEMPTS) {
            delay(DRAIN_POLL_INTERVAL_MS)
            val status = queue.status(id)
            if (status == null || status.status == OutboxStatus.DEAD_LETTER) break
        }
        if (queue.status(id)?.status == OutboxStatus.DEAD_LETTER) {
            mutationIssue.value = MutationIssue.REJECTED
        }
        pending.value = pending.value.filterNot { it.id == id }
        reload()
    }

    private suspend fun seedPending() {
        val stored =
            queue
                .pending("/vaccines")
                .filter { it.method == "POST" }
                .filter { preview -> pending.value.none { it.id == preview.id } }
        if (stored.isEmpty()) return
        pending.value = pending.value + stored.map { PendingVaccine(it.id, name = "") }
    }

    private suspend fun settlePending() {
        if (pending.value.isEmpty()) return
        pending.value = pending.value.filter { queue.status(it.id) != null }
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
            initializer { VaccinesViewModel(queue, repo, drainAfterQueue, pullSync) }
        }
    }
}

/**
 * Phase H — owns the Clinical Events screen (list-only for v2; the rich event
 * detail + occurrence logging stay in the PWA).
 *
 * **Offline-first (M5):** the list reads from the clinical-record cache via
 * [ClinicalRecordRepository.observeClinicalEvents] (Room-backed, reactive,
 * offline); [reload] only refreshes the cache. Also reloads on the Phase G
 * pull signal.
 */
class ClinicalEventsViewModel(
    private val queue: MutationQueue,
    private val repo: ClinicalRecordRepository,
    private val drainAfterQueue: () -> Unit = {},
    pullSync: PullSyncRepository? = null,
) : ViewModel() {
    private val refreshOutcome = MutableStateFlow<RefreshOutcome?>(null)
    private val pending = MutableStateFlow<List<PendingEvent>>(emptyList())
    private val mutationIssue = MutableStateFlow<MutationIssue?>(null)
    private val edits = RecordEdits(queue)

    val state: StateFlow<ClinicalEventsUiState> =
        combine(repo.observeClinicalEvents(), refreshOutcome, pending, mutationIssue) { events, outcome, pendingRows, issue ->
            when {
                events.isNotEmpty() || pendingRows.isNotEmpty() ->
                    ClinicalEventsUiState(loading = false, events = events, pending = pendingRows, mutationIssue = issue)
                outcome == null -> ClinicalEventsUiState(loading = true, mutationIssue = issue)
                outcome == RefreshOutcome.REFRESHED -> ClinicalEventsUiState(loading = false, mutationIssue = issue)
                else -> ClinicalEventsUiState(loading = false, error = "load failed", mutationIssue = issue)
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ClinicalEventsUiState())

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

    /** Refresh the clinical-event cache from the bridge (no-op on the network
     *  when offline). */
    fun reload() {
        viewModelScope.launch {
            refreshOutcome.value = repo.refreshClinicalEvents()
            settlePending()
        }
    }

    fun create(title: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            mutationIssue.value = null
            val outcome = runCatching { edits.createClinicalEvent(title.trim()) }.getOrNull()
            when (outcome) {
                null -> mutationIssue.value = MutationIssue.REJECTED
                is MutationOutcome.Queued -> {
                    pending.value = pending.value + PendingEvent(outcome.mutation.id, title.trim())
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

    fun delete(id: String) {
        viewModelScope.launch {
            mutationIssue.value = null
            when (val outcome = edits.deleteClinicalEvent(id, offline = true)) {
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

    private suspend fun awaitDrained(id: String) {
        for (attempt in 0 until DRAIN_POLL_ATTEMPTS) {
            delay(DRAIN_POLL_INTERVAL_MS)
            val status = queue.status(id)
            if (status == null || status.status == OutboxStatus.DEAD_LETTER) break
        }
        if (queue.status(id)?.status == OutboxStatus.DEAD_LETTER) {
            mutationIssue.value = MutationIssue.REJECTED
        }
        pending.value = pending.value.filterNot { it.id == id }
        reload()
    }

    private suspend fun seedPending() {
        val stored =
            queue
                .pending("/clinical-events")
                .filter { it.method == "POST" }
                .filter { preview -> pending.value.none { it.id == preview.id } }
        if (stored.isEmpty()) return
        pending.value = pending.value + stored.map { PendingEvent(it.id, title = "") }
    }

    private suspend fun settlePending() {
        if (pending.value.isEmpty()) return
        pending.value = pending.value.filter { queue.status(it.id) != null }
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
            initializer { ClinicalEventsViewModel(queue, repo, drainAfterQueue, pullSync) }
        }
    }
}
