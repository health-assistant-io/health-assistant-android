package io.healthassistant.shared.doses

import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Local copy of the `POST /dose-events` wire types. The published
 * `io.healthassistant:bridge-models` artifact does not carry the dose models
 * yet, so the app owns them here. This mirrors the server contract exactly
 * (`core/backend/app/schemas/dose_event.py` +
 * `health_assistant_bridge/provider.py::_create_dose_event`), which forbids
 * extra keys; `patient_id` is pinned by the bridge and is deliberately absent.
 */
@Serializable
enum class DoseEventStatus {
    @SerialName("taken") TAKEN,
    @SerialName("skipped") SKIPPED,
    @SerialName("snoozed") SNOOZED,
}

/** The exact `POST /dose-events` request body (snake_case, server-checked). */
@Serializable
data class DoseEventCreateRequest(
    @SerialName("medication_id") val medicationId: String,
    @SerialName("scheduled_at") val scheduledAt: String,
    val status: DoseEventStatus? = null,
    @SerialName("taken_at") val takenAt: String? = null,
    @SerialName("skipped_at") val skippedAt: String? = null,
    @SerialName("snoozed_until") val snoozedUntil: String? = null,
    val note: String? = null,
    @SerialName("client_uuid") val clientUuid: String,
)

/*
 * The dose ledger is append-only and truthful, one synced row per
 * (occurrence, action) — and per snooze target. `client_uuid` is
 * `dose-<medication>-<scheduledAtMs>-<status>`, with `-<snoozedUntilMs>`
 * appended for a snooze, so a Snoozed and a later Taken for the same occurrence
 * (and two snoozes to different targets) are distinct rows, each deduped on
 * retry. The final state of an occurrence is the newest row's status, and
 * "taken if any taken row exists" — the same rule the server and the offline
 * display use (`DoseLedger.occurrenceState`).
 */

/** The three dose actions the reminder surface exposes (W2.2.2). */
enum class DoseAction(val wire: String) {
    TAKEN("taken"),
    SKIPPED("skipped"),
    SNOOZED("snoozed"),
}

/**
 * W2.2.3 — the zone-independent identity of a scheduled occurrence: the local
 * date-time it was derived at (`YYYY-MM-DD HH:MM`) plus the zone id it was
 * derived in. Persisted on the dose row at action time so a later device-zone
 * change can still match the same dose instead of recomputing a different
 * instant.
 */
object DoseOccurrenceKeys {
    fun localKey(
        instant: Instant,
        zone: TimeZone,
    ): String {
        val local = instant.toLocalDateTime(zone)
        return "${local.date} ${pad2(local.hour)}:${pad2(local.minute)}"
    }

    private fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()
}

/**
 * The chosen snooze length. **30 minutes** is the default: the server's
 * missed-dose grace is 60 minutes and restarts from the synced `snoozed_until`,
 * so a 30-minute snooze keeps the dose inside the hour and still leaves room for
 * one more reminder before escalation. 10 minutes is too short to be a real
 * deferral; 60 minutes would land on the escalation boundary immediately.
 */
object SnoozeWindow {
    val DEFAULT: Duration = 30.minutes

    /** The instant a snooze chosen at [from] ends. */
    fun until(
        from: Instant,
        window: Duration = DEFAULT,
    ): Instant = from + window
}

/**
 * One dose action to report, independent of the wire/outbox ids. [at] is the
 * instant the patient acted; [scheduledAt] is the dose instant the reminder was
 * armed for (the server's escalation identity).
 */
data class DoseActionRequest(
    val medicationId: String,
    val scheduledAt: Instant,
    val action: DoseAction,
    val at: Instant,
    val note: String? = null,
    val snooze: Duration = SnoozeWindow.DEFAULT,
    /** The zone the occurrence was derived in; supplies the persisted identity. */
    val zone: TimeZone = TimeZone.currentSystemDefault(),
)

/**
 * Builds the exact `POST /dose-events` body (the generated bridge model
 * [DoseEventCreateRequest]). The app never invents a second shape: the body is
 * serialized from the shared model so the test decodes it back with the same
 * type. Timestamps are ISO-8601 UTC; null fields are omitted.
 *
 * `taken_at` is set only for [DoseAction.TAKEN], `skipped_at` only for
 * [DoseAction.SKIPPED], and `snoozed_until` only for [DoseAction.SNOOZED] — a
 * snooze is synced (never a local-only flag) so the server grace clock sees it.
 */
object DoseEventBodies {
    const val PATH = "/dose-events"

    /** The server's `DoseEventCreate.note` max length. */
    const val MAX_NOTE = 2000

    private val json =
        Json {
            encodeDefaults = false
            explicitNulls = false
        }

    fun create(
        clientUuid: String,
        request: DoseActionRequest,
    ): ByteArray {
        val status =
            when (request.action) {
                DoseAction.TAKEN -> DoseEventStatus.TAKEN
                DoseAction.SKIPPED -> DoseEventStatus.SKIPPED
                DoseAction.SNOOZED -> DoseEventStatus.SNOOZED
            }
        val model =
            DoseEventCreateRequest(
                medicationId = request.medicationId,
                scheduledAt = request.scheduledAt.toString(),
                status = status,
                takenAt = request.at.toString().takeIf { request.action == DoseAction.TAKEN },
                skippedAt = request.at.toString().takeIf { request.action == DoseAction.SKIPPED },
                snoozedUntil =
                    SnoozeWindow
                        .until(request.at, request.snooze)
                        .toString()
                        .takeIf { request.action == DoseAction.SNOOZED },
                note = request.note?.trim()?.take(MAX_NOTE)?.takeIf { it.isNotBlank() },
                clientUuid = clientUuid,
            )
        return json.encodeToString(DoseEventCreateRequest.serializer(), model).encodeToByteArray()
    }
}

/**
 * The one outbox id / `client_uuid` for a (occurrence, action) — and, for a
 * snooze, its target. Shared by every surface that can report it (notification
 * action and detail sheet) and stable across retries. The action is part of the
 * key so a snooze and a later taken for the same occurrence are two truthful
 * rows; the snooze target is part of the key so re-snoozing to a different time
 * is a new row while a retry of the same snooze is a duplicate.
 */
fun doseClientUuid(
    medicationId: String,
    scheduledAtMs: Long,
    action: DoseAction,
    snoozedUntilMs: Long? = null,
): String {
    val base = "dose-$medicationId-$scheduledAtMs-${action.wire}"
    return if (action == DoseAction.SNOOZED && snoozedUntilMs != null) "$base-$snoozedUntilMs" else base
}

/**
 * The local-only status for the **due** occurrence a reminder records at fire
 * time. It is never queued and never sent to the server: it lets the local
 * ledger say "this dose was due" without pretending it was taken, so adherence
 * still counts a missed dose honestly.
 */
const val DOSE_STATUS_SCHEDULED = "scheduled"

/** Local sync state of a mirrored dose row (the outbox is the truth). */
enum class DoseSyncState {
    PENDING,
    SYNCED,
    DEAD_LETTER,

    /** Recorded on this device only; there is deliberately no outbox item. */
    LOCAL,
}

/**
 * The local Room mirror of a server `medication_dose_event` row (W2.2.1). The
 * primary key is the outbox id ([clientUuid] = `client_uuid`), which now encodes
 * **(occurrence, action)**, so the ledger keeps one row per action: a Snoozed
 * and a later Taken for the same occurrence are two truthful rows. A replay of
 * the same action updates one row. Timestamps are epoch milliseconds; [actor] is
 * null until the device knows it (the server fills the accountable user).
 */
data class LocalDoseRow(
    val clientUuid: String,
    val connectionId: String,
    val medicationId: String,
    val scheduledAtMs: Long,
    val scheduledLocalKey: String? = null,
    val scheduledZoneId: String? = null,
    val status: String,
    val takenAtMs: Long? = null,
    val skippedAtMs: Long? = null,
    val snoozedUntilMs: Long? = null,
    val actor: String? = null,
    val source: String = "app",
    val note: String? = null,
    val syncState: DoseSyncState = DoseSyncState.PENDING,
    val deadReason: String? = null,
    val createdAtMs: Long,
    val updatedAtMs: Long = createdAtMs,
)

/** Platform storage seam for [LocalDoseRow] (Room on Android, in-memory in tests). */
interface DoseRowStore {
    suspend fun upsert(row: LocalDoseRow)

    suspend fun get(
        connectionId: String,
        clientUuid: String,
    ): LocalDoseRow?

    suspend fun pending(connectionId: String): List<LocalDoseRow>

    suspend fun all(connectionId: String): List<LocalDoseRow>

    suspend fun markSyncState(
        connectionId: String,
        clientUuid: String,
        state: DoseSyncState,
        deadReason: String?,
        updatedAtMs: Long,
    )
}

/**
 * Reads the local ledger exactly as the server does: the final state of an
 * occurrence is the **newest row by action time**, except that **any taken row
 * wins** ("taken if any taken row exists"). Because the local row is keyed by
 * `(occurrence, action)`, the offline display and the synced ledger agree.
 */
object DoseLedger {
    fun occurrenceState(
        rows: List<LocalDoseRow>,
        medicationId: String,
        scheduledAtMs: Long,
    ): LocalDoseRow? {
        val occurrence =
            rows.filter { it.medicationId == medicationId && it.scheduledAtMs == scheduledAtMs }
        val taken =
            occurrence
                .filter { it.status == DoseAction.TAKEN.wire }
                .maxByOrNull { it.createdAtMs }
        return taken ?: occurrence.maxByOrNull { it.createdAtMs }
    }
}

/**
 * Writes a dose action through the durable outbox and keeps the local mirror's
 * sync state honest.
 *
 * - The outbox item id **is** the `client_uuid`: a replay of the same id returns
 *   the server's existing row (HTTP 200), which `SyncCoordinator` treats as a
 *   success and removes from the outbox. [reconcile] then flips the local row to
 *   [DoseSyncState.SYNCED] — the pending state clears, no second row, no error.
 * - A permanently rejected item is dead-lettered by the coordinator with its
 *   status/reason; [reconcile] copies that reason into the local row, and the
 *   existing Sync-screen dead-letter list already shows it (never silent).
 * - A transient failure stays `PENDING` with backoff; [reconcile] leaves it alone
 *   so the next drain retries it.
 */
class DoseLog(
    private val queue: MutationQueue,
    private val store: DoseRowStore,
    private val idGenerator: () -> String,
    private val clock: () -> Long,
) {
    /**
     * Mirror [request] locally, then queue the `POST /dose-events`. [clientUuid]
     * is supplied for a retryable notification action (deterministic id so a
     * duplicate delivery resolves to one row) and generated otherwise.
     */
    suspend fun record(
        connectionId: String,
        request: DoseActionRequest,
        clientUuid: String? = null,
    ): LocalDoseRow {
        val id = clientUuid?.takeIf { it.isNotBlank() } ?: idGenerator()
        val now = clock()
        val atMs = request.at.toEpochMilliseconds()
        val row =
            LocalDoseRow(
                clientUuid = id,
                connectionId = connectionId,
                medicationId = request.medicationId,
                scheduledAtMs = request.scheduledAt.toEpochMilliseconds(),
                scheduledLocalKey = DoseOccurrenceKeys.localKey(request.scheduledAt, request.zone),
                scheduledZoneId = request.zone.id,
                status = request.action.wire,
                takenAtMs = atMs.takeIf { request.action == DoseAction.TAKEN },
                skippedAtMs = atMs.takeIf { request.action == DoseAction.SKIPPED },
                snoozedUntilMs =
                    SnoozeWindow
                        .until(request.at, request.snooze)
                        .toEpochMilliseconds()
                        .takeIf { request.action == DoseAction.SNOOZED },
                source = "app",
                note = request.note?.trim()?.take(DoseEventBodies.MAX_NOTE)?.takeIf { it.isNotBlank() },
                syncState = DoseSyncState.PENDING,
                createdAtMs = now,
                updatedAtMs = now,
            )
        // Enqueue FIRST, then mirror. A crash between the two leaves the outbox
        // item intact (it still syncs); the reverse order stranded a PENDING row
        // with no outbox item that reconcile would wrongly mark SYNCED.
        val queued =
            runCatching {
                queue.create(DoseEventBodies.PATH, id) { uid -> DoseEventBodies.create(uid, request) }
            }
        if (queued.isFailure) {
            val reason = queued.exceptionOrNull()?.let { it::class.simpleName } ?: "queue failed"
            val dead = row.copy(syncState = DoseSyncState.DEAD_LETTER, deadReason = reason)
            store.upsert(dead)
            return dead
        }
        store.upsert(row)
        return store.get(connectionId, id) ?: row
    }

    /**
     * Record that one scheduled occurrence was **due** at [scheduledAt]. The row
     * is local-only ([DoseSyncState.LOCAL], no outbox item, never sent to the
     * server) and keyed by the occurrence so a worker replay upserts one row.
     * A later Taken/Skipped/Snoozed row keeps its own id and supersedes this one
     * in [DoseLedger] (taken wins; otherwise the newest row wins), so recording
     * the due time can never fabricate adherence.
     */
    suspend fun recordDue(
        connectionId: String,
        medicationId: String,
        scheduledAt: Instant,
        zone: TimeZone,
    ): LocalDoseRow {
        val id = "due-$medicationId-${scheduledAt.toEpochMilliseconds()}"
        store.get(connectionId, id)?.let { return it }
        val now = clock()
        val row =
            LocalDoseRow(
                clientUuid = id,
                connectionId = connectionId,
                medicationId = medicationId,
                scheduledAtMs = scheduledAt.toEpochMilliseconds(),
                scheduledLocalKey = DoseOccurrenceKeys.localKey(scheduledAt, zone),
                scheduledZoneId = zone.id,
                status = DOSE_STATUS_SCHEDULED,
                source = "reminder",
                syncState = DoseSyncState.LOCAL,
                createdAtMs = now,
                updatedAtMs = now,
            )
        store.upsert(row)
        return store.get(connectionId, id) ?: row
    }

    /**
     * Settle every local row still marked `PENDING` against the outbox:
     * drained/duplicate (status gone) → SYNCED; dead-lettered → DEAD_LETTER + the
     * coordinator's reason; still queued/in-flight → untouched.
     */
    suspend fun reconcile(connectionId: String) {
        val now = clock()
        for (row in store.pending(connectionId)) {
            when (val status = queue.status(row.clientUuid)) {
                null -> store.markSyncState(connectionId, row.clientUuid, DoseSyncState.SYNCED, null, now)
                else ->
                    if (status.status == OutboxStatus.DEAD_LETTER) {
                        store.markSyncState(
                            connectionId,
                            row.clientUuid,
                            DoseSyncState.DEAD_LETTER,
                            status.deadReason ?: "rejected",
                            now,
                        )
                    }
            }
        }
    }
}
