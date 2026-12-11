package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.data.PullSyncRepository
import io.healthassistant.bridge.Medication
import io.healthassistant.shared.data.ClinicalRecordBodies
import io.healthassistant.shared.data.RecordEdits
import io.healthassistant.shared.data.displayName
import io.healthassistant.shared.data.repository.ClinicalRecordRepository
import io.healthassistant.shared.data.repository.RefreshOutcome
import io.healthassistant.shared.reminders.DoseTime
import io.healthassistant.shared.reminders.MedicationSchedule
import io.healthassistant.shared.reminders.MedicationSchedules
import io.healthassistant.shared.reminders.NextDose
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.time.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** A medication create accepted by the outbox but not yet confirmed by the
 *  server (BUG-012) — rendered as a "pending" row until a refresh shows it. */
data class PendingMedication(
    val id: String,
    val name: String,
    val dosage: String?,
)

/**
 * Phase H + W2.1 — immutable UI state for the Medications screen. [medications]
 * keeps its last value across refreshes (a silent reload after add/delete doesn't
 * blank the list); [pending] holds creates the durable outbox has accepted but
 * the server has not confirmed yet; [schedules] and [nextDoses] are derived from
 * the medication record ([MedicationSchedules]) in one resolved IANA zone;
 * [pendingSchedules] holds the ids of medications whose schedule edit is still in
 * the outbox; [loading] is true only for the first load; [error] holds a
 * human-readable failure message.
 */
data class MedicationsUiState(
    val loading: Boolean = true,
    val medications: List<Medication> = emptyList(),
    val pending: List<PendingMedication> = emptyList(),
    val error: String? = null,
    val mutationIssue: MutationIssue? = null,
    val submitting: Boolean = false,
    val schedules: Map<String, MedicationSchedule> = emptyMap(),
    val nextDoses: Map<String, NextDose> = emptyMap(),
    val dueDoses: Map<String, NextDose> = emptyMap(),
    val pendingSchedules: Set<String> = emptySet(),
)

/**
 * Phase H + W2.1 — owns the Medications screen (list + add + delete + schedule).
 *
 * **Offline-first (M5):** the list reads from the clinical-record cache via
 * [ClinicalRecordRepository.observeMedications] (Room-backed, reactive,
 * offline). [reload] only refreshes the cache; offline or a failed refresh
 * keeps the saved list on screen.
 *
 * **Reminder schedule (W2.1):** the next dose is derived from the record's FHIR
 * `frequency` — never from a server trigger and never from a locally invented
 * hour. An edit writes `PUT /medications/{id}` through [MutationQueue.update]
 * (server rebuilds its triggers), shows "pending" while the durable outbox still
 * holds it, and surfaces a clear reason (conflict vs rejection) when the server
 * refuses it.
 *
 * **Durable mutations (BUG-012):** creates go through [MutationQueue.create]
 * (client UUID as the idempotency key) and appear immediately as pending rows;
 * deletes are online-only so a transient failure surfaces "needs a connection".
 */
class MedicationsViewModel(
    private val queue: MutationQueue,
    private val repo: ClinicalRecordRepository,
    private val drainAfterQueue: () -> Unit = {},
    pullSync: PullSyncRepository? = null,
    private val reschedule: () -> Unit = {},
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
    private val nowMs: () -> Long = { SystemClock.nowMs() },
) : ViewModel() {
    private data class ScheduleEdit(
        val outboxId: String,
        val medicationId: String,
    )

    private data class Panel(
        val issue: MutationIssue? = null,
        val edits: List<ScheduleEdit> = emptyList(),
    )

    private val submitting = MutableStateFlow(false)
    private val refreshOutcome = MutableStateFlow<RefreshOutcome?>(null)
    private val pending = MutableStateFlow<List<PendingMedication>>(emptyList())
    private val panel = MutableStateFlow(Panel())
    private val edits = RecordEdits(queue)

    val state: StateFlow<MedicationsUiState> =
        combine(
            repo.observeMedications(),
            refreshOutcome,
            submitting,
            pending,
            panel,
        ) { meds, outcome, submittingFlag, pendingRows, panelState ->
            val active = meds.filter { it.status?.uppercase() == "ACTIVE" }
            val schedules = active.associate { it.id to MedicationSchedules.fromRecord(it) }
            val now = Instant.fromEpochMilliseconds(nowMs())
            val nextDoses =
                schedules
                    .mapNotNull { (id, schedule) ->
                        MedicationSchedules.nextDose(now, zone, schedule)?.let { id to it }
                    }.toMap()
            val dueDoses =
                schedules
                    .mapNotNull { (id, schedule) ->
                        MedicationSchedules.mostRecentDose(now, zone, schedule)?.let { id to it }
                    }.toMap()
            val derived =
                DerivedState(
                    schedules = schedules,
                    nextDoses = nextDoses,
                    dueDoses = dueDoses,
                    pendingSchedules = panelState.edits.map { it.medicationId }.toSet(),
                )
            when {
                meds.isNotEmpty() || pendingRows.isNotEmpty() ->
                    MedicationsUiState(
                        loading = false,
                        medications = meds,
                        pending = pendingRows,
                        error = null,
                        mutationIssue = panelState.issue,
                        submitting = submittingFlag,
                        schedules = derived.schedules,
                        nextDoses = derived.nextDoses,
                        dueDoses = derived.dueDoses,
                        pendingSchedules = derived.pendingSchedules,
                    )
                outcome == null ->
                    MedicationsUiState(
                        loading = true,
                        mutationIssue = panelState.issue,
                        submitting = submittingFlag,
                        dueDoses = derived.dueDoses,
                        pendingSchedules = derived.pendingSchedules,
                    )
                outcome == RefreshOutcome.REFRESHED ->
                    MedicationsUiState(
                        loading = false,
                        mutationIssue = panelState.issue,
                        submitting = submittingFlag,
                        dueDoses = derived.dueDoses,
                        pendingSchedules = derived.pendingSchedules,
                    )
                else ->
                    MedicationsUiState(
                        loading = false,
                        error = "load failed",
                        mutationIssue = panelState.issue,
                        submitting = submittingFlag,
                        dueDoses = derived.dueDoses,
                        pendingSchedules = derived.pendingSchedules,
                    )
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, MedicationsUiState())

    init {
        viewModelScope.launch {
            seedPending()
            seedEdits()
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
            panel.value = panel.value.copy(issue = null)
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
                panel.value = panel.value.copy(issue = MutationIssue.REJECTED)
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
                is MutationOutcome.Conflict -> panel.value = panel.value.copy(issue = MutationIssue.CONFLICT)
                is MutationOutcome.Rejected -> panel.value = panel.value.copy(issue = MutationIssue.REJECTED)
                is MutationOutcome.RetryLater -> panel.value = panel.value.copy(issue = MutationIssue.NEEDS_CONNECTION)
            }
        }
    }

    /**
     * W2.1 — edit one medication's reminder schedule. The body is a `PUT
     * /medications/{id}` with only the `frequency` block; the server rebuilds its
     * triggers, so the device never writes a trigger. Offline the edit stays in
     * the outbox and the row shows "saving" until it drains; a rejection or a
     * server-side conflict is surfaced and the schedule is re-read from the
     * server (never silently overwritten).
     */
    fun editSchedule(
        medicationId: String,
        times: List<DoseTime>,
        daysOfWeek: Set<Int>,
        asNeeded: Boolean,
        everyNDays: Int? = null,
    ) {
        viewModelScope.launch {
            panel.value = panel.value.copy(issue = null)
            // Carry the record's existing cadence through unless the user changed
            // it: the editor only owns the fields it shows.
            val existing =
                state.value.medications
                    .firstOrNull { it.id == medicationId }
                    ?.frequency
            val body =
                ClinicalRecordBodies.medicationScheduleUpdateBody(
                    times = times,
                    daysOfWeek = daysOfWeek,
                    asNeeded = asNeeded,
                    everyNDays = everyNDays,
                    existing = existing,
                )
            val outcome = runCatching { queue.update("/medications/$medicationId", body) }.getOrNull()
            if (outcome == null) {
                panel.value = panel.value.copy(issue = MutationIssue.REJECTED)
                return@launch
            }
            when (outcome) {
                is MutationOutcome.Sent -> {
                    reschedule()
                    reload()
                }
                is MutationOutcome.Queued -> {
                    val id = outcome.mutation.id
                    panel.value = panel.value.copy(edits = panel.value.edits + ScheduleEdit(id, medicationId))
                    drainAfterQueue()
                    awaitEditDrained(id)
                }
                is MutationOutcome.Conflict -> {
                    panel.value = panel.value.copy(issue = MutationIssue.CONFLICT)
                    reload()
                }
                is MutationOutcome.Rejected -> panel.value = panel.value.copy(issue = MutationIssue.REJECTED)
                is MutationOutcome.RetryLater -> panel.value = panel.value.copy(issue = MutationIssue.NEEDS_CONNECTION)
            }
        }
    }

    /** Soft-delete a medication. Online-only: on success the cached row drops
     *  instantly; without a connection (or on a server conflict) the row stays
     *  and the reason is surfaced. */
    fun delete(id: String) {
        viewModelScope.launch {
            panel.value = panel.value.copy(issue = null)
            val outcome = runCatching { queue.delete("/medications/$id") }.getOrNull()
            if (outcome == null) {
                panel.value = panel.value.copy(issue = MutationIssue.REJECTED)
            } else {
                when (outcome) {
                    is MutationOutcome.Sent -> {
                        repo.onMedicationDeleted(id)
                        reschedule()
                    }
                    is MutationOutcome.Conflict -> panel.value = panel.value.copy(issue = MutationIssue.CONFLICT)
                    is MutationOutcome.Rejected -> panel.value = panel.value.copy(issue = MutationIssue.REJECTED)
                    is MutationOutcome.RetryLater -> panel.value = panel.value.copy(issue = MutationIssue.NEEDS_CONNECTION)
                    is MutationOutcome.Queued -> Unit
                }
            }
            reload()
        }
    }

    /** Edit the dose text through the outbox; a transient failure queues it,
     *  a server refusal is shown (never silently dropped). */
    fun editDose(
        medicationId: String,
        dosage: String?,
    ) {
        submitEdit { edits.editMedicationDose(medicationId, dosage) }
    }

    /** Stop a medication through the outbox (`PUT` status `STOPPED`). */
    fun stop(medicationId: String) {
        submitEdit { edits.stopMedication(medicationId) }
    }

    private fun submitEdit(block: suspend () -> MutationOutcome) {
        viewModelScope.launch {
            panel.value = panel.value.copy(issue = null)
            when (val outcome = runCatching { block() }.getOrNull()) {
                null -> panel.value = panel.value.copy(issue = MutationIssue.REJECTED)
                is MutationOutcome.Queued -> {
                    drainAfterQueue()
                    awaitDrained(outcome.mutation.id)
                }
                is MutationOutcome.Sent -> reload()
                is MutationOutcome.Conflict -> panel.value = panel.value.copy(issue = MutationIssue.CONFLICT)
                is MutationOutcome.Rejected -> panel.value = panel.value.copy(issue = MutationIssue.REJECTED)
                is MutationOutcome.RetryLater -> panel.value = panel.value.copy(issue = MutationIssue.NEEDS_CONNECTION)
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

    /** Poll one queued schedule edit: clear the "saving" state once it drains,
     *  or surface why the server refused it (the dead-letter is never silent). */
    private suspend fun awaitEditDrained(outboxId: String) {
        for (attempt in 0 until DRAIN_POLL_ATTEMPTS) {
            delay(DRAIN_POLL_INTERVAL_MS)
            val status = queue.status(outboxId)
            when {
                status == null -> {
                    removeEdit(outboxId)
                    reschedule()
                    reload()
                    return
                }
                status.status == OutboxStatus.DEAD_LETTER -> {
                    removeEdit(outboxId)
                    panel.value =
                        panel.value.copy(
                            issue = if (status.conflict) MutationIssue.CONFLICT else MutationIssue.REJECTED,
                        )
                    reload()
                    return
                }
            }
        }
    }

    private fun removeEdit(outboxId: String) {
        panel.value =
            panel.value.copy(
                edits = panel.value.edits.filterNot { it.outboxId == outboxId },
            )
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

    /** Restore the schedule edits the outbox still holds (payload-free previews:
     *  only the outbox id + `/medications/{id}` path survive a restart). */
    private suspend fun seedEdits() {
        val stored =
            queue
                .pending("/medications", limit = 200)
                .filter { it.method == "PUT" }
                .mapNotNull { preview ->
                    val medicationId =
                        preview.path.removePrefix("/medications/").takeIf { it.isNotBlank() }
                            ?: return@mapNotNull null
                    ScheduleEdit(preview.id, medicationId)
                }.filter { edit -> panel.value.edits.none { it.outboxId == edit.outboxId } }
        if (stored.isEmpty()) return
        panel.value = panel.value.copy(edits = panel.value.edits + stored)
    }

    /** Reconcile the pending rows with the outbox: drop a drained row once the
     *  server snapshot shows it, surface a dead-lettered create, and settle the
     *  schedule edits the same way (a restart must not hide a refused edit). */
    private suspend fun settlePending() {
        if (pending.value.isEmpty() && panel.value.edits.isEmpty()) return
        val cachedNames = repo.observeMedications().first()
        val names = cachedNames.mapNotNull { it.displayName?.trim()?.lowercase() }.toSet()
        val kept = mutableListOf<PendingMedication>()
        for (row in pending.value) {
            val status = queue.status(row.id)
            when {
                status == null -> if (row.name.isBlank() || row.name.lowercase() in names) Unit else kept += row
                status.status == OutboxStatus.DEAD_LETTER ->
                    panel.value =
                        panel.value.copy(
                            issue = if (status.conflict) MutationIssue.CONFLICT else MutationIssue.REJECTED,
                        )
                else -> kept += row
            }
        }
        pending.value = kept

        var settled = false
        val keptEdits = mutableListOf<ScheduleEdit>()
        for (edit in panel.value.edits) {
            val status = queue.status(edit.outboxId)
            when {
                status == null -> settled = true
                status.status == OutboxStatus.DEAD_LETTER -> {
                    settled = true
                    panel.value =
                        panel.value.copy(
                            issue = if (status.conflict) MutationIssue.CONFLICT else MutationIssue.REJECTED,
                        )
                }
                else -> keptEdits += edit
            }
        }
        if (settled) {
            panel.value = panel.value.copy(edits = keptEdits)
            reschedule()
        }
    }

    private data class DerivedState(
        val schedules: Map<String, MedicationSchedule>,
        val nextDoses: Map<String, NextDose>,
        val dueDoses: Map<String, NextDose>,
        val pendingSchedules: Set<String>,
    )

    companion object {
        private const val DRAIN_POLL_ATTEMPTS = 10
        private const val DRAIN_POLL_INTERVAL_MS = 400L

        fun factory(
            queue: MutationQueue,
            repo: ClinicalRecordRepository,
            drainAfterQueue: () -> Unit = {},
            pullSync: PullSyncRepository? = null,
            reschedule: () -> Unit = {},
            zone: TimeZone = TimeZone.currentSystemDefault(),
        ) = viewModelFactory {
            initializer { MedicationsViewModel(queue, repo, drainAfterQueue, pullSync, reschedule, zone) }
        }
    }
}
